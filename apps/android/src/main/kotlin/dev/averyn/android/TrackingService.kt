package dev.averyn.android

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.averyn.android.ble.BleSensor
import dev.averyn.client.CueLanguage
import dev.averyn.client.UnitFormat
import dev.averyn.client.cueSentence
import dev.averyn.client.formatDuration
import dev.averyn.domain.ActivityState
import dev.averyn.domain.LocationSample
import dev.averyn.domain.Reason
import dev.averyn.tracking.ActivityRecorder
import dev.averyn.tracking.DroppedInputReason
import dev.averyn.tracking.LiveSnapshot
import dev.averyn.tracking.RecoveryResult
import dev.averyn.tracking.ResumeAction
import dev.averyn.tracking.SplitCue
import dev.averyn.tracking.isUsableFirstFix
import dev.averyn.tracking.planLaunchRecovery
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.io.IOException
import java.util.concurrent.Executors

private const val NOTIFICATION_CHANNEL_ID = "tracking"
private const val NOTIFICATION_ID = 1

/** No fix for this long while RECORDING: the user is told, the recording goes on (S2, S5). */
internal const val GPS_GAP_WARNING_MS = 5L * 60 * 1000

internal fun noFixForTooLong(
    state: ActivityState,
    nowMs: Long,
    lastFixMs: Long,
): Boolean = state == ActivityState.RECORDING && lastFixMs > 0 && nowMs - lastFixMs > GPS_GAP_WARNING_MS

private const val LOCATION_INTERVAL_MS = 1_000L

/**
 * Foreground service driving the shared [ActivityRecorder] (TDD-0001 section 5.1: native code is thin, it only
 * converts platform callbacks to [LocationSample] and calls into shared/). Uses the platform
 * [LocationManager] directly — no Google Play Services dependency, so the app works on de-Googled devices.
 *
 * START_STICKY means the system recreates this service after the process was killed, with a fresh, IDLE
 * recorder and no intent. That is the recovery path (TDD-0006 section 5.1): it resumes the interrupted activity by
 * itself when the interruption is recent and precise location is granted, and otherwise asks the user with a
 * notification. It never leaves a "Recording" notification up while fixes are being thrown away.
 */
class TrackingService : Service() {
    private val binder = LocalBinder()
    private lateinit var locationManager: LocationManager
    private val app: AverynApplication get() = application as AverynApplication
    private val recorder: ActivityRecorder get() = app.recorder

    /** The sensor of this recording, null while none is in use. */
    private var sensor: BleSensor? = null

    /** Coroutine scope for best-effort HR sensor connection; cancelled when the service stops. */
    private val hrScope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private var hrActive = false

    // Recovery after a kill/reboot replays the whole stored file: do it off the service's main thread
    // to avoid blocking onStartCommand (ANR risk on long activities, S11).
    private val recoveryExecutor =
        Executors.newSingleThreadExecutor { r ->
            Thread(r, "TrackingService-recovery").apply { isDaemon = true }
        }
    private var removeRecorderListener: (() -> Unit)? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    // Watchdog: if RECORDING but no fix arrives for too long, surface it instead of staying silent (S5).
    private val watchdogHandler = Handler(Looper.getMainLooper())
    private var lastFixMs: Long = 0
    private var gpsLostPosted = false

    private val recordPrefs by lazy { RecordPrefs(this) }
    private val voice by lazy {
        VoiceCues(this, onNoVoice = { app.voiceMissing = true }, onSilenced = { app.voiceSilenced = it })
    }

    private var notifiedState: ActivityState? = null
    private var notifiedMs = 0L

    // The watchdog, the consent refresh and the strap rescan are Handler timers, which stop while the CPU sleeps; with
    // no fix arriving (a tunnel, a pocket) nothing else wakes it. Held only while PREPARING/RECORDING (D4); S8 measures
    // its cost.
    private var wakeLock: PowerManager.WakeLock? = null

    /** The activity is recorded from its sensor alone (ADR-0044): no location is asked for, started or waited for. */
    private val indoor: Boolean get() = recorder.currentMetadata()?.sport?.usesLocation == false

    private val seaLevel by lazy { SeaLevel(this) }
    private val barometer by lazy { Barometer(this) }

    companion object {
        private const val WATCHDOG_CHECK_INTERVAL_MS = 2L * 60 * 1000 // check every 2 minutes
        private const val NOTIFICATION_EVERY_MS = 5_000L
        private const val WAKE_LOCK_MAX_MS = 14L * 60 * 60 * 1000 // a leak ends by itself; the longest run is far below
        private val ACTIVE_STATES = setOf(ActivityState.PREPARING, ActivityState.RECORDING, ActivityState.PAUSED)
    }

    private val watchdogRunnable: Runnable =
        Runnable {
            // A silence is surfaced, never ended: a tunnel or a gym must not cost the rest of the run. The
            // gap is in the stored samples (diagnostics); the user sees the notice and can open the app.
            if (noFixForTooLong(recorder.currentState, SystemClock.elapsedRealtime(), lastFixMs)) {
                postSignalLostNotification(this@TrackingService, indoor)
                gpsLostPosted = true
            }
            // The consent is the server's answer: ask again while recording, so a consent withdrawn in the
            // meantime stops the heart-rate intervals within a couple of minutes (ADR-0021).
            if (recorder.currentState == ActivityState.RECORDING ||
                recorder.currentState == ActivityState.PREPARING
            ) {
                app.refreshConsents()
            }
            // A strap that was switched on after the start, or was out of range for the first scan, is looked for
            // again: start() does nothing while a strap is connected, and scans for a few seconds otherwise.
            if (recorder.currentState == ActivityState.RECORDING) {
                if (hrActive) {
                    sensor?.let { s -> hrScope.launch { s.start(recorder.currentActivityId ?: "") } }
                } else if (indoor) {
                    startHr() // Bluetooth was off: outdoors the next fix does this
                }
            }
            watchdogHandler.postDelayed(watchdogRunnable, WATCHDOG_CHECK_INTERVAL_MS)
        }

    inner class LocalBinder : Binder() {
        val service: TrackingService get() = this@TrackingService
    }

    private val listener =
        object : LocationListener {
            override fun onLocationChanged(location: Location) {
                // A coarse or cached first fix is stored like any other, but does not start the recording.
                val ageMs = (SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / 1_000_000
                if (recorder.currentState == ActivityState.PREPARING &&
                    isUsableFirstFix(location.takeIf { it.hasAccuracy() }?.accuracy?.toDouble(), ageMs)
                ) {
                    try {
                        recorder.gpsReady(SystemClock.elapsedRealtime(), System.currentTimeMillis())
                    } catch (_: IOException) {
                        // The event could not be written: the recorder is still PREPARING, and the next fix retries.
                        recorder.recordDroppedInput(DroppedInputReason.STORAGE_WRITE_FAILED)
                    }
                }
                // Not only on the first fix: a recovered activity, or one resumed after an interruption, is
                // RECORDING without ever passing through PREPARING, and its strap has to start too.
                if (recorder.currentState == ActivityState.RECORDING) startHr()
                // Always forward the fix: ActivityRecorder.onSample stores it in every non-terminal state
                // (F5) and only feeds live metrics while RECORDING — gating the call itself here would
                // silently lose every fix that arrives while PAUSED instead of just excluding it from metrics.
                val sample =
                    try {
                        location.toSample()
                    } catch (e: IllegalArgumentException) {
                        // A fix the sample model rejects (NaN, out-of-range): counted, never a crash.
                        recorder.recordDroppedInput(DroppedInputReason.INVALID_SAMPLE)
                        return
                    }
                recorder.onSample(sample)
                signalSeen()
            }

            @Deprecated("Deprecated in Java") // required override pre-API 29; no-op, no status info to act on
            override fun onStatusChanged(
                provider: String?,
                status: Int,
                extras: Bundle?,
            ) {}

            override fun onProviderEnabled(provider: String) {}

            override fun onProviderDisabled(provider: String) {
                // F9: a permission/provider change mid-activity is surfaced, not a silent stop. The user
                // resumes explicitly once the provider is back (no auto-resume: less surprising). A provider
                // lost while still PREPARING (before the first fix) has no "resume" to offer, so it fails
                // outright instead of pausing — otherwise the activity would wait for GPS forever.
                interrupt(Reason.PROVIDER_DISABLED)
                // The phone is in a pocket: without this the run is lost to PAUSED while the notification still says
                // "Recording". The same tap-to-resume notice the recovery uses.
                if (recorder.currentState == ActivityState.PAUSED) postInterruptedNotification(this@TrackingService)
            }
        }

    /** The source of the recording is alive: a fix, or indoors a heart rate. */
    private fun signalSeen() {
        lastFixMs = SystemClock.elapsedRealtime()
        if (!gpsLostPosted) return
        cancelGpsLostNotification(this)
        gpsLostPosted = false
    }

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(LocationManager::class.java)
        createNotificationChannel()
        recorder.onSplit = ::onSplit // from onSample, which the location listener calls on the main thread
        // A recovery emits from a background thread; the wake lock and the sensor belong to the main one.
        removeRecorderListener =
            app.addRecorderListener { snapshot ->
                if (Looper.myLooper() == mainHandler.looper) {
                    onRecorderState(snapshot.state)
                    refreshNotification(snapshot)
                } else {
                    // The state is read again when it runs: a newer one may have been handled meanwhile.
                    mainHandler.post { if (removeRecorderListener != null) onRecorderState(recorder.currentState) }
                }
            }
    }

    /** With the setting off nothing starts: no engine, no audio focus (V5). */
    private fun onSplit(split: SplitCue) {
        if (!recordPrefs.voiceCues) return
        val language = CueLanguage.of(resources.configuration.locales[0].toLanguageTag())
        voice.say(cueSentence(split, language), language)
    }

    private fun onRecorderState(state: ActivityState) {
        // Stop the HR sensor when the activity reaches a terminal state (stop/fail initiated from the UI).
        if (state.isTerminal) {
            stopHr()
            app.refreshConsents() // a withdrawal made while recording may still have fields to blank
        }
        updateWakeLock(state)
        // A FAILED activity (the provider lost before the first fix, a full disk) has nothing left to feed: the
        // service ends instead of sitting in the foreground with a notification and no recording.
        if (state == ActivityState.FAILED) stopSelf()
    }

    /**
     * The foreground service types this run needs: location unless the activity is known to be indoor, connected device
     * when the app may talk to a Bluetooth device (Android 14+ refuses a type whose permission is missing). After a
     * kill the activity is not known yet, so without the location permission the sensor alone starts the service: the
     * recovery then asks the user if the activity needs the location.
     * The types do not exist before Android 10, where the service has no type at all.
     */
    private fun foregroundServiceType(): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 0
        val hasBluetooth =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        // Before Android 12 the search for the sensor is a use of the location: indoors too, where it is allowed.
        val scanIsLocation = Build.VERSION.SDK_INT < Build.VERSION_CODES.S
        val sensorOnly = hasBluetooth && (!hasPreciseLocation() || (indoor && !scanIsLocation))
        val location = if (sensorOnly) 0 else ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        val device = if (hasBluetooth) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        return location or device
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification(),
                foregroundServiceType(),
            )
        } catch (e: RuntimeException) {
            // The connectedDevice type needs the Bluetooth permission the user may have refused: the location
            // type alone still starts the service, and the strap is then simply not used.
            try {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    buildNotification(),
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                    } else {
                        0
                    },
                )
            } catch (fallback: RuntimeException) {
                // Android 12+ refuses a foreground start from the background (a sticky restart can be one). The
                // activity stays interrupted in the store; the user is one tap away from resuming it.
                postInterruptedNotification(this)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        // The consent is the server's answer, not the app's: ask before the first interval is recorded.
        app.refreshConsents()
        // If the recorder already serves an activity (started from the UI), just keep feeding fixes.
        if (recorder.currentState in ACTIVE_STATES) {
            startLocationUpdates()
            return START_STICKY
        }
        // System-initiated restart (sticky, boot): look for an interrupted activity off the main thread.
        // A recovery is already in flight (the screen's): it starts this service again when it is done.
        if (app.recoveryInFlight.getAndSet(true)) return START_STICKY
        recoveryExecutor.execute {
            try {
                val hasActivity = hasActivityToRecord()
                if (!hasActivity) {
                    mainHandler.post { stopSelf() }
                    return@execute
                }
                mainHandler.post { startLocationUpdates() }
            } finally {
                app.recoveryInFlight.set(false)
            }
        }
        return START_STICKY
    }

    /**
     * True when the recorder has an activity this service should feed. A recorder that is IDLE here means the
     * process was recreated: look for the interrupted activity and resume it, or ask the user to.
     */
    private fun hasActivityToRecord(): Boolean {
        when (recorder.currentState) {
            ActivityState.PREPARING, ActivityState.RECORDING, ActivityState.PAUSED -> return true
            ActivityState.IDLE -> {}
            else -> return false // terminal or finishing: a stray restart of a service that is no longer needed
        }
        val app = application as AverynApplication
        val elapsedMs = SystemClock.elapsedRealtime()
        val timeMs = System.currentTimeMillis()
        val plan = app.store.planLaunchRecovery(elapsedMs, timeMs, hasPrecisePermission = canRecordInBackground(this))
        if (plan.finishedOlder > 0) enqueueSync(this)
        val decision = plan.decision ?: return false
        if (decision.action == ResumeAction.ASK_USER) {
            postInterruptedNotification(this)
            return false
        }
        // An activity file that cannot be recovered (a full disk, a corrupt first line) must not end the process:
        // START_STICKY would restart it into the same crash. It stays interrupted on disk; the user is told.
        val result =
            try {
                runBlocking { app.loadUnits() } // off the main thread: see recoveryExecutor
                recorder.recover(decision.metadata.activityId, elapsedMs, timeMs)
            } catch (e: Exception) {
                Log.w("Averyn", "recovery failed: ${e.javaClass.simpleName}")
                postInterruptedNotification(this)
                return false
            }
        return when (result) {
            is RecoveryResult.Resumed -> true
            is RecoveryResult.Completed -> {
                enqueueSync(this)
                false
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        removeRecorderListener?.invoke()
        removeRecorderListener = null
        recorder.onSplit = null
        voice.close()
        locationManager.removeUpdates(listener)
        watchdogHandler.removeCallbacks(watchdogRunnable)
        cancelGpsLostNotification(this)
        updateWakeLock(ActivityState.IDLE)
        seaLevel.close()
        stopHr()
        hrScope.coroutineContext[Job]?.cancel()
        super.onDestroy()
    }

    /**
     * Starts the strap for the activity being recorded, once. Best-effort: a missing strap never stops GPS
     * tracking. The adapter calls back on a Bluetooth thread and the recorder is not thread-safe, so every value
     * is handed to the main thread, where the fixes arrive too.
     */
    private fun startHr() {
        val chosen = app.sensor
        if (hrActive || !chosen.isAvailable) return
        val signal = indoor
        hrActive = true
        sensor = chosen
        chosen.onSample = { sample ->
            mainHandler.post {
                app.feedHeartRate(sample)
                if (signal) signalSeen()
            }
        }
        chosen.onRrInterval = { rr -> mainHandler.post { app.feedRrInterval(rr) } }
        chosen.onInvalid = { mainHandler.post { app.feedInvalidHeartRate() } }
        chosen.onDropped = { reason -> mainHandler.post { recorder.recordDroppedInput(reason) } }
        hrScope.launch { chosen.start(recorder.currentActivityId ?: "") }
    }

    /** Stops the HR sensor and clears the flag so a new activity can start it again. */
    private fun stopHr() {
        if (!hrActive) return
        hrActive = false
        sensor?.let { s -> hrScope.launch { s.stop() } }
        sensor = null
    }

    private fun updateWakeLock(state: ActivityState) {
        val wanted = state == ActivityState.PREPARING || state == ActivityState.RECORDING
        if (wanted && !indoor) barometer.start() else barometer.stop()
        val held = wakeLock
        if (wanted && held == null) {
            wakeLock =
                getSystemService(PowerManager::class.java)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "averyn:recording")
                    .apply { acquire(WAKE_LOCK_MAX_MS) }
        } else if (!wanted && held != null) {
            if (held.isHeld) held.release()
            wakeLock = null
        }
    }

    private fun hasPreciseLocation() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private fun startLocationUpdates() {
        if (indoor) {
            startHr()
            startWatchdog()
            return
        }
        // Checked inline (not through hasPreciseLocation()) so lint sees the guard on requestLocationUpdates below.
        val granted =
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        if (!granted) {
            interruptAndStop(Reason.PERMISSION_REVOKED)
            return
        }
        if (!locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            interruptAndStop(Reason.PROVIDER_DISABLED)
            return
        }
        try {
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, LOCATION_INTERVAL_MS, 0f, listener)
        } catch (e: SecurityException) {
            // Android 14+: background restart with only while-in-use location throws here. The activity stays
            // interrupted in the store; the user is one tap away from resuming it — never a crash loop.
            interruptAndStop(Reason.PERMISSION_REVOKED)
            return
        }
        startWatchdog()
    }

    /**
     * Watches for a silent loss of fixes, or of the sensor indoors, while recording (F1.7 / S5). The clock starts
     * now, so a restart that never gets a fix (no background location on Android 11-13) is told apart from a quiet start.
     */
    private fun startWatchdog() {
        lastFixMs = SystemClock.elapsedRealtime()
        watchdogHandler.removeCallbacks(watchdogRunnable) // one chain, however many times the service starts
        watchdogHandler.postDelayed(watchdogRunnable, WATCHDOG_CHECK_INTERVAL_MS)
    }

    /** Interrupts the activity for [reason] and stops this service: never leaves a "Recording" notification up
     * while fixes are being thrown away. */
    private fun interruptAndStop(reason: Reason) {
        interrupt(reason)
        stopHr()
        stopSelf()
        NotificationManagerCompat.from(this).cancel(NOTIFICATION_ID)
    }

    private fun interrupt(reason: Reason) {
        try {
            recorder.interrupt(SystemClock.elapsedRealtime(), System.currentTimeMillis(), reason)
        } catch (_: IOException) {
            // The pause could not be written (full disk): counted, and the activity stays as it was.
            recorder.recordDroppedInput(DroppedInputReason.STORAGE_WRITE_FAILED)
        }
    }

    private fun Location.toSample() =
        buildLocationSample(
            timeMs = time,
            elapsedRealtimeMs = elapsedRealtimeNanos / 1_000_000,
            latitude = latitude,
            longitude = longitude,
            accuracyM = if (hasAccuracy()) accuracy.toDouble() else null,
            altitudeM = if (hasAltitude()) altitude else null,
            speedMps = if (hasSpeed()) speed.toDouble() else null,
            bearingDeg = if (hasBearing()) bearing.toDouble() else null,
            mslAltitudeM = seaLevel.heightOf(this),
            verticalAccuracyM = if (hasVerticalAccuracy()) verticalAccuracyMeters.toDouble() else null,
            speedAccuracyMps = if (hasSpeedAccuracy()) speedAccuracyMetersPerSecond.toDouble() else null,
            pressureHpa = barometer.current(),
        )

    private fun createNotificationChannel() {
        val channel =
            NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                getString(R.string.channel_tracking),
                NotificationManager.IMPORTANCE_LOW,
            )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    /** The numbers in the notification: at once when the state changes, then every few seconds. */
    private fun refreshNotification(snapshot: LiveSnapshot) {
        if (snapshot.state != ActivityState.RECORDING && snapshot.state != ActivityState.PAUSED) return
        val now = SystemClock.elapsedRealtime()
        if (snapshot.state == notifiedState && now - notifiedMs < NOTIFICATION_EVERY_MS) return
        notifiedState = snapshot.state
        notifiedMs = now
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(snapshot))
    }

    private fun buildNotification(snapshot: LiveSnapshot = recorder.snapshot()): Notification {
        val open =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val paused = snapshot.state == ActivityState.PAUSED
        val title = if (paused) R.string.notif_paused_title else R.string.notif_recording_title
        val first =
            if (indoor) {
                snapshot.heartRate?.let { getString(R.string.sensors_bpm, it.bpm) }
                    ?: getString(R.string.live_sensor_off)
            } else {
                UnitFormat(app.units).distance(snapshot.metrics.distanceM)
            }
        return NotificationCompat
            .Builder(this, NOTIFICATION_CHANNEL_ID)
            .setContentTitle(getString(title))
            .setContentText("$first · ${formatDuration(snapshot.metrics.movingMs)}")
            .setSmallIcon(R.drawable.ic_stat_averyn)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(open)
            .build()
    }
}

/**
 * The platform-conversion part of `Location.toSample()`, pulled out as a pure function (no
 * `android.location.Location` dependency) so the accuracy/altitude/speed/bearing fallback logic is
 * unit-testable without Robolectric or an instrumented device (TDD-0001 section 8: this component can't be
 * fully verified on this project's dev machine, so what CAN be a plain unit test should be one — see
 * LocationSampleConversionTest).
 */
public fun buildLocationSample(
    timeMs: Long,
    elapsedRealtimeMs: Long,
    latitude: Double,
    longitude: Double,
    accuracyM: Double?,
    altitudeM: Double?,
    speedMps: Double?,
    bearingDeg: Double?,
    mslAltitudeM: Double?,
    verticalAccuracyM: Double?,
    speedAccuracyMps: Double?,
    pressureHpa: Double?,
) = LocationSample(
    timeMs = timeMs,
    elapsedRealtimeMs = elapsedRealtimeMs,
    latitude = latitude,
    longitude = longitude,
    // No accuracy reported is not "perfect" and not a number: it is unmeasured. The sample keeps that
    // distinction, and the activity's quality grade is UNKNOWN when nothing was measured (quality-v2).
    horizontalAccuracyM = accuracyM,
    altitudeM = altitudeM,
    speedMps = speedMps,
    bearingDeg = bearingDeg,
    mslAltitudeM = mslAltitudeM,
    verticalAccuracyM = verticalAccuracyM,
    speedAccuracyMps = speedAccuracyMps,
    pressureHpa = pressureHpa,
)
