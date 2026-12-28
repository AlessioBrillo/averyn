package dev.averyn.android

import android.app.Application
import android.os.BatteryManager
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.averyn.android.auth.AuthManager
import dev.averyn.android.ble.BleSensor
import dev.averyn.android.ble.SensorPrefs
import dev.averyn.api.UnitSystem
import dev.averyn.client.ApiFailureKind
import dev.averyn.client.AverynClient
import dev.averyn.client.HistoryRepository
import dev.averyn.client.METERS_PER_MILE
import dev.averyn.client.PhoneConsents
import dev.averyn.domain.ActivityState
import dev.averyn.sensors.HeartRateSample
import dev.averyn.sensors.RrInterval
import dev.averyn.sensors.SynapseConsents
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.IOException
import kotlinx.io.files.Path
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

class AverynApplication : Application() {
    val auth: AuthManager by lazy {
        AuthManager(this) {
            clearServerCache()
            appScope.launch { consentLock.withLock { applyConsents(consents.signedOut()) } }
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

    /** The calls of the social part and of the consents: a client of the server in use, rebuilt when it changes. */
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

    /** The strap or band the person picked (Settings › Sensors), and what goes up over mobile data. */
    val sensorPrefs: SensorPrefs by lazy { SensorPrefs(this) }

    /** The one sensor of a recording. Created lazily; harmless on a phone without Bluetooth or with nothing picked. */
    val sensor: BleSensor by lazy {
        BleSensor(this, store, sensorPrefs) { recorder.sinceStartMs(SystemClock.elapsedRealtime()) }
            .also {
                it.consents = bandConsents()
                it.recordRrIntervals = hasRrConsent
            }
    }

    /** What the person allowed, on this phone and on the account (ADR-0043). Changed only under [consentLock]. */
    var consents: PhoneConsents by mutableStateOf(PhoneConsents())
        private set

    private val consentStore by lazy { PhoneConsentStore(this) }
    private val consentLock = Mutex()

    /** Whether the intervals between heartbeats may be recorded right now. */
    val hasRrConsent: Boolean get() = "rr_recording" in consents.granted

    /** Of the consents, those the band is asked for: its stress class is not good enough to be recorded (ADR-0042). */
    private fun bandConsents() = SynapseConsents.fromScopes(consents.granted - "stress_monitoring")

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

    /** The new state is on the disk and in the sensor before anything of what it withdraws is erased. */
    private fun applyConsents(
        next: PhoneConsents,
        withdrawn: Set<String> = emptySet(),
    ) {
        if (next != consents) {
            consentStore.write(next)
            consents = next
        }
        sensor.recordRrIntervals = hasRrConsent
        sensor.consents = bandConsents()
        val liveId = liveActivityId()
        consentStore.pendingMask?.takeIf { it.activityId != liveId }?.let {
            store.maskSynapse(it.activityId, it.scopes)
            consentStore.pendingMask = null
        }
        if (withdrawn.isNotEmpty() && store.eraseWithdrawn(withdrawn, liveId) && liveId != null) {
            val before = consentStore.pendingMask?.scopes.orEmpty()
            consentStore.pendingMask = PendingMask(liveId, before + withdrawn)
        }
    }

    /** Allows or withdraws one scope on this phone. A withdrawal deletes what it covers, here and on the server. */
    fun setConsent(
        scope: String,
        allowed: Boolean,
    ) {
        appScope.launch {
            consentLock.withLock {
                if (allowed) {
                    applyConsents(consents.grant(scope))
                } else {
                    applyConsents(consents.revoke(scope), setOf(scope))
                }
            }
            refreshConsents()
        }
    }

    /** Lets the files of [scope] go up to the account too. False when the server did not take it. */
    suspend fun allowUpload(scope: String): Boolean {
        val token = runCatching { auth.freshAccessToken() }.getOrNull() ?: return false
        if (social().grantConsent(token, scope).failure != null) return false
        readConsents()
        enqueueSync(this)
        return scope in consents.uploadable
    }

    /** Brings the consents of the phone and of the account in step, in the background (ADR-0021, ADR-0043). */
    fun refreshConsents() {
        appScope.launch { readConsents() }
    }

    /**
     * Sends the withdrawals that wait, then reads what the account allows. Offline nothing changes: what the phone may
     * record is known here, and a short outage does not stop the band in the middle of a run.
     */
    private suspend fun readConsents() =
        consentLock.withLock {
            applyConsents(consents) // also what waited for the end of an activity
            val account = auth.accountKey ?: return@withLock
            // It throws on transient trouble (no network): a signed-in phone that is offline goes on recording.
            val token = runCatching { auth.freshAccessToken() }.getOrNull() ?: return@withLock
            applyConsents(consents.signedIn(account))
            val client = social()
            for (scope in consents.toRevoke) {
                if (client.revokeConsent(token, scope).failure == null) applyConsents(consents.revocationSent(scope))
            }
            val answer = client.consentRecords(token)
            val records = answer.value
            if (records != null) {
                val read = consents.afterRead(records)
                applyConsents(read.consents, read.withdrawn)
            } else if (answer.failure?.kind != ApiFailureKind.TRANSIENT) {
                applyConsents(consents.signedOut()) // refused: nothing goes up until it answers
            }
        }

    override fun onCreate() {
        super.onCreate()
        consents = consentStore.read() // before anything records: the phone knows them without asking anyone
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

/** An owner no account is equal to. */
private const val UNKNOWN_OWNER = "unknown"
