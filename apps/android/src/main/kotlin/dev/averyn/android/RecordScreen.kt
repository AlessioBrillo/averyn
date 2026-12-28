package dev.averyn.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.averyn.domain.ActivityState
import dev.averyn.domain.Sport
import dev.averyn.tracking.ActivityMetadata
import dev.averyn.tracking.LiveSnapshot
import dev.averyn.tracking.RecoveryResult
import dev.averyn.tracking.ResumeAction
import dev.averyn.tracking.planLaunchRecovery
import dev.averyn.tracking.preparingTooLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import java.util.UUID

private fun now() = SystemClock.elapsedRealtime() to System.currentTimeMillis()

/** [front] is the tab in front, or null when a settings page covers it: the screen then draws nothing. */
@Composable
internal fun RecordScreen(
    app: AverynApplication,
    front: AppTab?,
    onSensors: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val recorder = app.recorder
    var snapshot by remember { mutableStateOf(recorder.snapshot()) }
    var pendingRecovery by remember { mutableStateOf<ActivityMetadata?>(null) }
    // The activity that just ended: its summary takes the place of the controls until Done (TDD-0015 U4).
    var finishedId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingSport by remember { mutableStateOf(Sport.RUN) }
    // F5: a recovery that lost store lines is surfaced, never silent — see RecoveryResult.droppedRecordCount.
    var recoveryWarning by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var permissionMessage by remember { mutableStateOf<String?>(null) }
    // The location of the phone is off: nothing can be recorded, and the settings are one tap away.
    var locationOff by remember { mutableStateOf(false) }
    var confirmingStop by remember { mutableStateOf(false) }
    // Reloads the history when something was finished or recovered.
    var historyVersion by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()

    DisposableEffect(recorder) {
        val remove = app.addRecorderListener { snapshot = it }
        onDispose { remove() }
    }

    // The service ends a recording that has no source before the first fix: the buttons come back, and here is why.
    LaunchedEffect(snapshot.state) {
        if (snapshot.state != ActivityState.FAILED) return@LaunchedEffect
        if (hasPreciseLocation(context)) {
            locationOff = true
        } else {
            permissionMessage = resources.getString(R.string.precise_location_needed)
        }
    }
    OnResume { if (gpsEnabled(context)) locationOff = false }

    // Only one recovery at a time, for the screen and for the service restarted by the system (see the field).
    val recoveryInFlight = app.recoveryInFlight

    /** Recovers [metadata] into the app's recorder; [finishNow] closes it at its last known activity time.
     * The recover() replay is IO-bound (whole stored file), so it runs on IO; the UI state and the notification
     * are touched back on the main thread. Returns the result so the caller can start the foreground service
     * after it, or null when another recovery was already running. */
    suspend fun applyRecovery(
        metadata: ActivityMetadata,
        finishNow: Boolean,
    ): RecoveryResult? {
        if (!recoveryInFlight.compareAndSet(false, true)) return null
        try {
            val (elapsedMs, timeMs) = now()
            val (result, closed) =
                withContext(Dispatchers.IO) {
                    app.loadUnits()
                    val recovered = recorder.recover(metadata.activityId, elapsedMs, timeMs)
                    val diagnostics =
                        when {
                            recovered is RecoveryResult.Completed -> recovered.activity.diagnostics
                            recovered is RecoveryResult.Resumed && finishNow ->
                                // The last known activity time, not "now": the app can be reopened long after the
                                // kill, and stopping at wall-clock now would count that whole gap as moving time.
                                recorder.stop(recorder.lastKnownElapsedRealtimeMs, recorder.lastKnownTimeMs).diagnostics
                            else -> null
                        }
                    recovered to diagnostics
                }
            if (closed != null) {
                finishedId = closed.activityId
                enqueueSync(context)
            }
            val dropped =
                when (result) {
                    is RecoveryResult.Resumed -> result.droppedRecordCount
                    is RecoveryResult.Completed -> result.droppedRecordCount
                }
            recoveryWarning = droppedRecordWarning(resources, dropped)
            historyVersion++
            // The "tap to resume" notification is no longer needed once the activity has been recovered.
            NotificationManagerCompat.from(context).cancel(INTERRUPTED_NOTIFICATION_ID)
            return result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Exception and not RuntimeException, which an IOException is not.
            // A full disk or an unreadable file: the activity stays interrupted on disk, the app stays up.
            Log.w("Averyn", "recovery failed: ${e.javaClass.simpleName}")
            notice = resources.getString(R.string.recovery_unreadable)
            return null
        } finally {
            recoveryInFlight.set(false)
        }
    }

    // TDD-0001 F4 / TDD-0006 §5.1: an interruption is resumed by itself when it is recent and precise location is
    // granted (the service normally got there first); anything else is put to the user.
    LaunchedEffect(Unit) {
        if (recorder.currentState != ActivityState.IDLE) {
            // The process was recreated and the service got there first (a sticky restart runs in the background,
            // where location may be withheld): the screen is in the foreground now, so the service is started again
            // from here. It is a no-op for a service that already runs, and it registers the location updates anew.
            if (recorder.currentState in
                listOf(ActivityState.PREPARING, ActivityState.RECORDING, ActivityState.PAUSED)
            ) {
                context.startForegroundService(Intent(context, TrackingService::class.java))
            }
            return@LaunchedEffect
        }
        val (elapsedMs, timeMs) = now()
        // The tracking service restarted by the system runs the same plan; two at once would finish the same
        // older activity twice. The service's own recovery decides (its notification covers the user's choice).
        if (!recoveryInFlight.compareAndSet(false, true)) return@LaunchedEffect
        val plan =
            try {
                withContext(Dispatchers.IO) {
                    app.store.planLaunchRecovery(elapsedMs, timeMs, hasPreciseLocation(context))
                }
            } finally {
                recoveryInFlight.set(false)
            }
        if (plan.failure != null) notice = resources.getString(R.string.recovery_unreadable)
        val decision = plan.decision ?: return@LaunchedEffect
        if (plan.finishedOlder > 0) {
            enqueueSync(context)
            historyVersion++
        }
        // The tracking service restarted by the system may have recovered the same activity while the reads above
        // ran: recovering it twice would log a second RECOVERED event and restart the service for nothing.
        if (recorder.currentState != ActivityState.IDLE) return@LaunchedEffect
        if (decision.action == ResumeAction.RESUME_NOW) {
            // recover() replays the whole stored file: do it off the main thread so a long activity
            // (S11: ~10 k lines for 3 h) doesn't ANR the launcher. Start the foreground service back
            // on the main thread once IO is done.
            val result = applyRecovery(decision.metadata, finishNow = false)
            if (result is RecoveryResult.Resumed) {
                context.startForegroundService(Intent(context, TrackingService::class.java))
                notice = resources.getString(R.string.resumed_notice)
            }
        } else {
            pendingRecovery = decision.metadata
        }
    }

    /** Starts the recording, or says why it could not (a full disk refuses the file: nothing was started). */
    fun startNow() {
        locationOff = pendingSport.usesLocation && !gpsEnabled(context)
        if (locationOff) return
        try {
            startRecording(context, app, pendingSport)
        } catch (_: IOException) {
            notice = resources.getString(R.string.storage_failed)
        }
    }

    // "Allow all the time" (Android 10+) is what lets a recording the system killed come back by itself (S5, S6).
    // It is asked once per launch, after the precise location and with an explanation first; refusing it never
    // blocks a recording (the interrupted-activity notification is the fallback).
    var backgroundAsked by remember { mutableStateOf(app.permissionsAskedThisLaunch) }
    var backgroundExplain by remember { mutableStateOf(false) }
    val backgroundLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            if (recorder.currentState == ActivityState.IDLE) startNow()
        }

    /** The step before every start: the background permission once, then the recording. */
    fun startOrAskBackground() {
        val granted =
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        if (backgroundLocationWanted(Build.VERSION.SDK_INT, hasPreciseLocation(context), granted) && !backgroundAsked) {
            backgroundAsked = true
            backgroundExplain = true
        } else {
            startNow()
        }
    }

    if (backgroundExplain) {
        BackgroundLocationDialog(
            onAllow = {
                backgroundExplain = false
                backgroundLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            },
            onSkip = {
                backgroundExplain = false
                if (recorder.currentState == ActivityState.IDLE) startNow()
            },
        )
    }

    /** Completes an in-flight start/resume after the location grant; never starts a second activity
     * on top of one that is already PAUSED/RECORDING (that would throw IllegalStateException). */
    val permissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            val fineGranted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true
            val hasPrecise = fineGranted || hasPreciseLocation(context)
            permissionMessage = null
            if (!hasPrecise) {
                permissionMessage =
                    resources.getString(R.string.precise_location_needed)
                return@rememberLauncherForActivityResult
            }
            when (recorder.currentState) {
                ActivityState.IDLE -> startOrAskBackground()
                ActivityState.PAUSED -> {
                    val (e, t) = now()
                    try {
                        recorder.resume(e, t)
                        context.startForegroundService(Intent(context, TrackingService::class.java))
                    } catch (_: IOException) {
                        notice = resources.getString(R.string.storage_failed) // still PAUSED: Resume tries again
                    }
                }
                else -> {
                    // RECORDING/PREPARING/STOPPING/COMPLETED/FAILED: nothing to start or resume here.
                    // A pending recovery was already applied before the permission request.
                }
            }
        }

    // Whoever granted the location earlier is never sent through requestPermissions(), so the strap's Bluetooth
    // permissions and the notifications are asked here, once per launch, before the first recording.
    var optionalAsked by remember { mutableStateOf(app.permissionsAskedThisLaunch) }
    val optionalLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            // Refused or not, the recording goes on (GPS only without the strap).
            if (recorder.currentState == ActivityState.IDLE) startOrAskBackground()
        }

    /** Fine + coarse go together (Android 12+ ignores a fine-only request); notifications only where they exist. */
    fun requestPermissions() {
        val wanted =
            buildList {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
                // The heart-rate strap needs the Bluetooth permissions on Android 12+ (ADR-0020). They are
                // asked together with the location ones: refusing them only means the strap is not used, the
                // recording continues with GPS.
                addAll(bluetoothPermissions())
            }
        permissionLauncher.launch(wanted.toTypedArray())
    }

    pendingRecovery?.let { metadata ->
        RecoveryDialog(
            metadata = metadata,
            onResume = {
                pendingRecovery = null
                scope.launch {
                    val result = applyRecovery(metadata, finishNow = false)
                    if (result is RecoveryResult.Resumed) {
                        context.startForegroundService(Intent(context, TrackingService::class.java))
                    }
                    // Without precise location the service pauses the activity again at once: ask now, and the
                    // user resumes from the activity's own controls once it is granted.
                    if (metadata.sport.usesLocation && !hasPreciseLocation(context)) requestPermissions()
                }
            },
            onFinish = {
                pendingRecovery = null
                scope.launch { applyRecovery(metadata, finishNow = true) }
            },
        )
    }

    /** Ends the activity and shows its summary. */
    fun finish() {
        val (e, t) = now()
        try {
            val completed = recorder.stop(e, t)
            context.stopService(Intent(context, TrackingService::class.java))
            finishedId = completed.activityId
            historyVersion++
            enqueueSync(context)
        } catch (_: IOException) {
            notice = resources.getString(R.string.storage_failed)
        } catch (_: IllegalStateException) {
            // The state moved before the tap (an interruption): the screen shows the new one.
        }
    }

    if (confirmingStop) {
        StopDialog(
            onDismiss = { confirmingStop = false },
            onConfirm = {
                confirmingStop = false
                finish()
            },
        )
    }

    if (front != AppTab.RECORD && front != AppTab.ACTIVITIES) return
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            notice?.let { Text(it) }
            recoveryWarning?.let { Text(it) }
            permissionMessage?.let { Text(it) }
            if (locationOff) {
                Text(stringResource(R.string.location_off))
                Button(onClick = {
                    context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                }) { Text(stringResource(R.string.location_settings)) }
            }
            val finished = finishedId?.takeIf { snapshot.state == ActivityState.IDLE || snapshot.state.isTerminal }
            if (front == AppTab.RECORD && finished != null) {
                SummaryScreen(app, finished, onDone = { finishedId = null })
            } else if (front == AppTab.RECORD) {
                Controls(
                    app = app,
                    snapshot = snapshot,
                    onSensors = onSensors,
                    onStart = { sport ->
                        if (recoveryInFlight.get()) {
                            notice = resources.getString(R.string.recovery_in_progress)
                            return@Controls
                        }
                        pendingSport = sport
                        if (!sport.usesLocation) {
                            // Its sensor is all it records (ADR-0044): without one there is nothing to start.
                            permissionMessage = null
                            if (app.sensor.isAvailable) startNow() else onSensors()
                        } else if (hasPreciseLocation(context)) {
                            permissionMessage = null
                            val missing =
                                if (optionalAsked) {
                                    emptyList()
                                } else {
                                    optionalPermissionsMissing(Build.VERSION.SDK_INT) {
                                        ContextCompat.checkSelfPermission(context, it) ==
                                            PackageManager.PERMISSION_GRANTED
                                    }
                                }
                            optionalAsked = true
                            if (missing.isEmpty()) {
                                startOrAskBackground()
                            } else {
                                optionalLauncher.launch(missing.toTypedArray())
                            }
                        } else {
                            requestPermissions()
                        }
                    },
                    onPause = {
                        val (e, t) = now()
                        try {
                            recorder.pause(e, t)
                        } catch (_: IOException) {
                            notice = resources.getString(R.string.storage_failed)
                        } catch (_: IllegalStateException) {
                            // An interruption paused it first: nothing to do, the screen already shows PAUSED.
                        }
                    },
                    onResume = {
                        val usesLocation = recorder.currentMetadata()?.sport?.usesLocation != false
                        if (!usesLocation || hasPreciseLocation(context)) {
                            locationOff = usesLocation && !gpsEnabled(context)
                            if (locationOff) return@Controls // resumed now, it would be paused again at once
                            val (e, t) = now()
                            try {
                                recorder.resume(e, t)
                            } catch (_: IOException) {
                                notice = resources.getString(R.string.storage_failed)
                                return@Controls
                            } catch (_: IllegalStateException) {
                                return@Controls // already recording again: nothing to resume
                            }
                            // The service may have stopped itself while the activity was paused for a missing
                            // permission or a disabled provider: starting it again is a no-op when it is running.
                            context.startForegroundService(Intent(context, TrackingService::class.java))
                        } else {
                            requestPermissions()
                        }
                    },
                    onStop = { confirmingStop = true },
                    onFinish = ::finish,
                    preparingSinceMs = recorder.currentMetadata()?.startedAtMs ?: 0L,
                    onCancel = {
                        try {
                            recorder.cancel()
                        } catch (_: IllegalStateException) {
                            // The first fix arrived meanwhile and the recording started: the screen shows it, Cancel is gone.
                            return@Controls
                        }
                        context.stopService(Intent(context, TrackingService::class.java))
                        historyVersion++
                    },
                )
                if (!recordingFillsScreen(AppTab.RECORD, null, snapshot.state)) BatteryGuidance()
            }
            if (front == AppTab.ACTIVITIES) HistorySection(app, refreshKey = historyVersion to snapshot.state)
        }
    }
}

/**
 * TDD-0001 §8 (OEM battery killers): when the system may put the app to sleep, say so and open the right
 * settings page. It does not ask for the exemption permission itself (Play policy, TDD-0006 §5.7).
 */
@Composable
private fun BatteryGuidance() {
    val context = LocalContext.current
    var exempt by remember { mutableStateOf(isIgnoringBatteryOptimizations(context)) }
    OnResume { exempt = isIgnoringBatteryOptimizations(context) }
    if (exempt) return
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(stringResource(R.string.battery_guidance))
        Button(onClick = {
            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }) { Text(stringResource(R.string.battery_settings)) }
    }
}

@Composable
private fun Controls(
    app: AverynApplication,
    snapshot: LiveSnapshot,
    onStart: (Sport) -> Unit,
    onSensors: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onFinish: () -> Unit,
    onCancel: () -> Unit,
    preparingSinceMs: Long,
) {
    when (snapshot.state) {
        ActivityState.IDLE, ActivityState.FAILED, ActivityState.COMPLETED ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Sport.entries.forEach { sport ->
                        Button(onClick = { onStart(sport) }, modifier = Modifier.heightIn(min = 72.dp)) {
                            Text(sportName(sport), style = MaterialTheme.typography.titleLarge)
                        }
                    }
                }
                SensorRow(app, onSensors)
            }
        ActivityState.PREPARING ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.waiting_for_gps))
                // A notice, never a reason to give up (TDD-0006 5.7): a late fix still starts the activity.
                var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
                LaunchedEffect(Unit) {
                    while (true) {
                        delay(10_000)
                        nowMs = System.currentTimeMillis()
                    }
                }
                if (preparingTooLong(nowMs, preparingSinceMs)) Text(stringResource(R.string.waiting_for_gps_long))
                Button(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
            }
        ActivityState.RECORDING, ActivityState.PAUSED ->
            LiveScreen(app, snapshot, onPause, onResume, onAskFinish = onStop, onFinish = onFinish)
        ActivityState.STOPPING ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.finishing))
                // Only stays here when the last write failed (a full disk): Stop tries to close the activity again.
                Button(onClick = onStop) { Text(stringResource(R.string.stop)) }
            }
    }
}

@Composable
internal fun sportName(sport: Sport): String =
    stringResource(
        when (sport) {
            Sport.RUN -> R.string.sport_run
            Sport.RIDE -> R.string.sport_ride
            Sport.WALK -> R.string.sport_walk
            Sport.HIKE -> R.string.sport_hike
            Sport.INDOOR -> R.string.sport_indoor
        },
    )

@Composable
private fun RecoveryDialog(
    metadata: ActivityMetadata,
    onResume: () -> Unit,
    onFinish: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.recovery_title)) },
        text = { Text(stringResource(R.string.recovery_text, sportName(metadata.sport))) },
        confirmButton = { TextButton(onClick = onResume) { Text(stringResource(R.string.resume)) } },
        dismissButton = { TextButton(onClick = onFinish) { Text(stringResource(R.string.finish_now)) } },
    )
}

@Composable
private fun BackgroundLocationDialog(
    onAllow: () -> Unit,
    onSkip: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onSkip,
        title = { Text(stringResource(R.string.background_location_title)) },
        text = { Text(stringResource(R.string.background_location_text)) },
        confirmButton = { TextButton(onClick = onAllow) { Text(stringResource(R.string.background_location_allow)) } },
        dismissButton = { TextButton(onClick = onSkip) { Text(stringResource(R.string.background_location_skip)) } },
    )
}

private fun droppedRecordWarning(
    resources: android.content.res.Resources,
    droppedRecordCount: Int,
): String? =
    if (droppedRecordCount > 0) {
        resources.getString(R.string.recovery_lost, droppedRecordCount)
    } else {
        null
    }

/** Whether the source of the recording is on: the location switch of the phone. */
private fun gpsEnabled(context: android.content.Context): Boolean =
    context.getSystemService(LocationManager::class.java).isProviderEnabled(LocationManager.GPS_PROVIDER)

private fun startRecording(
    context: android.content.Context,
    app: AverynApplication,
    sport: Sport,
) {
    val (elapsedMs, timeMs) = now()
    app.recorder.splitUnitM = splitUnitM(app.units)
    app.recorder.start(UUID.randomUUID().toString(), sport, elapsedMs, timeMs)
    context.startForegroundService(Intent(context, TrackingService::class.java))
}

@Composable
private fun StopDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.stop_confirm_title)) },
        text = { Text(stringResource(R.string.stop_confirm_text)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.stop)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
