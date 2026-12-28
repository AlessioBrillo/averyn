package dev.averyn.android

import android.app.Application
import android.os.BatteryManager
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.averyn.android.auth.AuthManager
import dev.averyn.android.ble.BandPrefs
import dev.averyn.android.ble.BleHrAdapter
import dev.averyn.android.ble.HrSensor
import dev.averyn.android.ble.SynapseBleAdapter
import dev.averyn.api.ConsentGrant
import dev.averyn.api.UnitSystem
import dev.averyn.client.ApiFailureKind
import dev.averyn.client.ApiResult
import dev.averyn.client.AverynClient
import dev.averyn.client.HistoryRepository
import dev.averyn.client.METERS_PER_MILE
import dev.averyn.domain.ActivityState
import dev.averyn.sensors.HeartRateSample
import dev.averyn.sensors.RrInterval
import dev.averyn.sync.SyncStatusStore
import dev.averyn.tracking.ActivityRecorder
import dev.averyn.tracking.ActivityStore
import dev.averyn.tracking.DroppedInputReason
import dev.averyn.tracking.LiveSnapshot
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.io.IOException
import kotlinx.io.files.Path
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

class AverynApplication : Application() {
    val auth: AuthManager by lazy {
        AuthManager(this) {
            clearServerCache()
            consentCache.edit().clear().apply()
            uploadQuestion = null
            cancelSync(this) // an upload of the old session must not mark an activity for the next one
        }
    }
    val store: ActivityStore by lazy { ActivityStore(Path(filesDir.absolutePath, "activities")) }

    private val syncStatuses by lazy { SyncStatusStore(store) }

    /**
     * Another account signed in and there are this many activities on the phone: nothing is uploaded until the user says
     * whether they are of this account ([answerUploadQuestion]). Null when there is nothing to ask.
     */
    var uploadQuestion: Int? by mutableStateOf(null)
        private set

    /** Before a sign-in: states left by a build that did not write whose they are belong to nobody known. */
    fun beforeSignIn() {
        if (auth.syncOwner == null && syncStatuses.hasAny()) auth.syncOwner = UNKNOWN_OWNER
    }

    /** Whether the sync may run for the account signed in now; raises [uploadQuestion] when only the user can tell. */
    fun syncAllowed(): Boolean {
        val account = auth.accountKey ?: return true
        val count = if (auth.syncOwner == null || auth.syncOwner == account) 0 else syncStatuses.finishedCount()
        if (count == 0) {
            if (auth.syncOwner != account) auth.syncOwner = account
            return true
        }
        uploadQuestion = count
        return false
    }

    /** The answer to [uploadQuestion]. The owner is written last: a kill half way asks again. */
    fun answerUploadQuestion(upload: Boolean) {
        val account = auth.accountKey ?: return
        if (upload) syncStatuses.startOver() else syncStatuses.keepAll(exceptId = liveActivityId())
        auth.syncOwner = account
        uploadQuestion = null
        enqueueSync(this)
    }

    /** One activity kept on the phone goes up after all. */
    fun uploadKept(activityId: String) {
        syncStatuses.uploadAgain(activityId)
        enqueueSync(this, byUser = true)
    }

    /** The activity being recorded now, if any. */
    internal fun liveActivityId(): String? =
        recorder.takeIf { it.currentState != ActivityState.IDLE && !it.currentState.isTerminal }?.currentActivityId

    /** The consents this account has given, as last known. */
    val consentScopes: Set<String> get() = consentCache.getStringSet(CONSENT_SCOPES_KEY, null).orEmpty()

    /** More than one reader of the recorder's state (the screen, the service): a single slot made one erase the other. */
    private val recorderListeners = CopyOnWriteArrayList<(LiveSnapshot) -> Unit>()

    /** Registers [listener]; the returned function removes it. */
    fun addRecorderListener(listener: (LiveSnapshot) -> Unit): () -> Unit {
        recorderListeners += listener
        return { recorderListeners -= listener }
    }

    /**
     * One recovery at a time for the whole process. The screen and the service (restarted by the system) can both
     * find an interrupted activity at launch: two replays of the same file would log a second RECOVERED event, and
     * the recorder is not thread-safe.
     */
    val recoveryInFlight = AtomicBoolean(false)

    val recorder: ActivityRecorder by lazy {
        ActivityRecorder(store).apply {
            origin = { recordingOrigin(this@AverynApplication) }
            listener = { snapshot -> recorderListeners.forEach { it(snapshot) } }
            batteryPercent = {
                val percent =
                    getSystemService(BatteryManager::class.java)
                        .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                percent.takeIf { it in 0..100 } // the API returns a negative value when unsupported
            }
        }
    }

    /** The copy of the server on this device (TDD-0011): its own directory, never the store of the activities. */
    private val serverCacheDirectory: File by lazy { File(filesDir, "server-cache") }

    /** The history of the account: the server, the cache and the device. Rebuilt when the server changes. */
    private var historyRepository: HistoryRepository? = null
    private var historyServerUrl: String? = null

    fun history(): HistoryRepository {
        val server = auth.serverUrl.orEmpty()
        val current = historyRepository
        if (current != null && historyServerUrl == server) return current
        val created =
            HistoryRepository.create(
                store = store,
                cacheDirectory = serverCacheDirectory.absolutePath,
                serverUrl = server,
                profileDirectory = File(filesDir, "profile").absolutePath,
                nowMs = { System.currentTimeMillis() },
            )
        historyRepository = created
        historyServerUrl = server
        return created
    }

    /** The social calls (TDD-0018): a client of the server in use, rebuilt when the server changes. */
    private var socialClient: AverynClient? = null
    private var socialServerUrl: String? = null

    fun social(): AverynClient {
        val server = auth.serverUrl.orEmpty()
        socialClient?.takeIf { socialServerUrl == server }?.let { return it }
        return AverynClient.create(server).also {
            socialClient = it
            socialServerUrl = server
        }
    }

    /** The server an invitation link proposed (Invitation.kt), until the user answers. */
    var invitation: String? by mutableStateOf(null)

    /** The first run just asked for the permissions a recording can do without: the first Start does not ask again. */
    var permissionsAskedThisLaunch = false

    /**
     * Throws the copy of the server away: the session ended, or the server changed.
     *
     * The copy holds the coordinates of the activities of the account: it belongs to the session.
     */
    fun clearServerCache() {
        serverCacheDirectory.deleteRecursively()
    }

    /**
     * The unit system the numbers are written in (TDD-0012). It is read from the profile of the account and
     * remembered in the copy of the server, so it holds offline; a state, so every screen follows a change.
     */
    var units: UnitSystem by mutableStateOf(UnitSystem.METRIC)

    /**
     * Reads the units this phone last knew. The recording is the first screen and its splits are cut in this unit, so it
     * cannot wait for the history to be opened; a recovery calls it before it rebuilds the splits.
     */
    suspend fun loadUnits() {
        units = history().cachedUnits()
        recorder.splitUnitM = splitUnitM(units)
    }

    /** The phone has no voice for the language of the app: said on the recording screen, which has the switch. */
    var voiceMissing: Boolean by mutableStateOf(false)

    /** The phone did not let the last cue be heard. */
    var voiceSilenced: Boolean by mutableStateOf(false)

    /** BLE heart-rate adapter (standard GATT 0x180D/0x2A37). Created lazily so the app installs on
     *  devices without Bluetooth too (the adapter itself is harmless when Bluetooth is off). */
    val hrAdapter: BleHrAdapter by lazy { BleHrAdapter(this) }

    /** What the user chose about a SYNAPSE band (ADR-0030): the sensor, its address, raw over mobile data. */
    val bandPrefs: BandPrefs by lazy { BandPrefs(this) }

    /** The SYNAPSE band: heart rate for the recording plus the two sidecars, under the consents below. */
    val synapseAdapter: SynapseBleAdapter by lazy {
        SynapseBleAdapter(this, store, bandPrefs) { recorder.sinceStartMs(SystemClock.elapsedRealtime()) }
    }

    /** The consents of the band's signals as the server last said (ADR-0021); none until the first answer. */
    @Volatile
    var synapseConsents: dev.averyn.sensors.SynapseConsents = dev.averyn.sensors.SynapseConsents.NONE
        private set

    /** The sensor of the next recording: the band if the user chose it, otherwise the heart-rate strap. */
    val sensor: HrSensor
        get() =
            if (bandPrefs.useBand) {
                synapseAdapter.also {
                    it.consents = synapseConsents
                    it.recordRrIntervals = hasRrConsent // fail closed: never what it was when last used
                }
            } else {
                hrAdapter
            }

    /** Whether RR intervals (Health class) may be recorded right now. Consent is server-authoritative
     *  (ADR-0021); this cache is populated from GET /v1/consents and failed closed (false) until then. */
    var hasRrConsent = false
        private set

    fun setRrConsent(granted: Boolean) {
        hasRrConsent = granted
        hrAdapter.recordRrIntervals = granted
        synapseAdapter.recordRrIntervals = granted
    }

    /** The scope the heart-rate sidecar needs: without it the raw intervals are never recorded. */
    private val rrConsentScope = "rr_recording"

    /** Work that outlives an activity: the consent refresh runs here. */
    private val appScope =
        CoroutineScope(
            SupervisorJob() + Dispatchers.IO +
                // Net for background work that throws: the class only, never the message (it can carry a URL).
                CoroutineExceptionHandler {
                    _,
                    e,
                    ->
                    Log.w("Averyn", "background task failed: ${e.javaClass.simpleName}")
                },
        )

    /** The last consents the server confirmed for the signed-in account; emptied when the session ends. */
    private val consentCache by lazy { getSharedPreferences("averyn_consents", MODE_PRIVATE) }

    /**
     * Asks the server which consents the user has and caches them (ADR-0021). The server is authoritative:
     * a revocation there stops the recording here at the next refresh. Uses the shared client so the
     * consent read path is implemented once, not per platform. Offline, the last answer holds (ADR-0021: the device
     * caches the grant): a short outage no longer turns every consent off and stops the band in the middle of a run.
     */
    fun refreshConsents() {
        appScope.launch {
            val result: ApiResult<List<ConsentGrant>>? =
                try {
                    // freshAccessToken() throws on transient trouble (no network): inside the try, like the call
                    // below, so a signed-in phone that is offline keeps recording instead of dying here.
                    val token = auth.freshAccessToken() ?: return@launch
                    history().client.consents(token)
                } catch (e: Exception) {
                    null
                }
            val cached = consentScopes
            val scopes = consentScopesAfterRead(result, cached)
            if (scopes != cached) consentCache.edit().putStringSet(CONSENT_SCOPES_KEY, scopes).apply()
            setRrConsent(scopes.contains(rrConsentScope))
            synapseConsents =
                dev.averyn.sensors.SynapseConsents
                    .fromScopes(scopes)
            if (bandPrefs.useBand) synapseAdapter.consents = synapseConsents
        }
    }

    override fun onCreate() {
        super.onCreate()
        // The first start of a build that writes whose the states are: they are of who is signed in.
        if (auth.syncOwner == null) auth.accountKey?.let { auth.syncOwner = it }
        // Anything finished earlier and not uploaded yet (offline, killed, signed out) goes up now.
        if (auth.serverUrl != null) enqueueSync(this)
        refreshConsents()
        // The activities recorded by an older build have no local summary yet: they get one, in the background
        // (TDD-0011), so their numbers are there even without a connection.
        appScope.launch {
            // Killed before the first fix: nothing was recorded, and the file would stay for good.
            // The activity this process is recording (a Start tapped at once) is not that file.
            val liveId = recorder.currentActivityId
            loadUnits()
            store.discardEmptyPreparing(exceptId = liveId, nowTimeMs = System.currentTimeMillis())
            // Killed before the first usable fix but holding data: closed as FAILED, kept, and now due for sync.
            if (store.failOrphanedPreparing(exceptId = liveId, nowTimeMs = System.currentTimeMillis()) > 0) {
                enqueueSync(this@AverynApplication)
            }
            store.backfillLocalSummaries()
        }
    }
}

/** The length of a split, and of a voice cue, in the unit of the profile. */
internal fun splitUnitM(units: UnitSystem): Double = if (units == UnitSystem.IMPERIAL) METERS_PER_MILE else 1_000.0

/** Forwards HR samples from the adapter to the recorder while an activity is RECORDING, and stores RR
 *  intervals in the consent-gated sidecar. */
fun AverynApplication.feedHeartRate(sample: HeartRateSample) {
    recorder.onHeartRate(sample)
}

fun AverynApplication.feedInvalidHeartRate() {
    recorder.recordDroppedInput(DroppedInputReason.INVALID_HEART_RATE)
}

fun AverynApplication.feedRrInterval(rr: RrInterval) {
    if (!hasRrConsent) return
    val activityId = recorder.currentActivityId ?: return
    // A callback already posted when the activity ended: its sidecar belongs to a finished (possibly uploaded) one.
    if (recorder.currentState.isTerminal) return
    try {
        // The sidecar gets its own header before the first interval: a file without one has no activity to
        // belong to (ADR-0020). The check is a file existence test, not a read of the file, for every interval.
        if (!store.hasRr(activityId)) {
            recorder.currentMetadata()?.let { store.createRrMetadata(it) }
        }
        store.appendRrInterval(activityId, rr)
    } catch (_: IOException) {
        // A full disk: the interval is lost and counted, and the main thread (where this runs) stays up.
        recorder.recordDroppedInput(DroppedInputReason.STORAGE_WRITE_FAILED)
    }
}

private const val CONSENT_SCOPES_KEY = "scopes"

/** An owner no account is equal to. */
private const val UNKNOWN_OWNER = "unknown"

/**
 * The consent scopes in force after a read of `GET /v1/consents` ([result] null when the call threw). The server's
 * answer when there is one; the [cached] one when the server could not be reached (ADR-0021: offline-safe within a
 * session); nothing when the server refused (signed out, account gone: fail closed).
 */
internal fun consentScopesAfterRead(
    result: ApiResult<List<ConsentGrant>>?,
    cached: Set<String>,
): Set<String> {
    val grants = result?.value
    return when {
        grants != null -> grants.map { it.scope }.toSet()
        result == null || result.failure?.kind == ApiFailureKind.TRANSIENT -> cached
        else -> emptySet()
    }
}
