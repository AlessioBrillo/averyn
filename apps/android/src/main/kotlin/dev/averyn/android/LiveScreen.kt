package dev.averyn.android

import android.content.Context
import android.os.SystemClock
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.averyn.analysis.heartRateZoneOf
import dev.averyn.android.ble.SensorState
import dev.averyn.api.UnitSystem
import dev.averyn.client.UnitFormat
import dev.averyn.client.formatDuration
import dev.averyn.domain.ActivityState
import dev.averyn.metrics.ActivitySnapshot
import dev.averyn.metrics.STATIONARY_SPEED_MPS
import dev.averyn.tracking.LiveSnapshot
import dev.averyn.tracking.QualityGrade
import dev.averyn.tracking.SplitCue
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** With no fix or no heart rate for this long the number on the screen is old, and the screen says so. */
private const val SIGNAL_OLD_MS = 10_000L

/** How long Finish is held. Longer than a long press of the system: a pocket must not end an activity. */
private const val HOLD_TO_FINISH_MS = 1_000L

/** What the user chose for the recording screen; on this phone only. */
internal class RecordPrefs(
    context: Context,
) {
    private val prefs = context.getSharedPreferences("averyn_record", Context.MODE_PRIVATE)

    /** Off by default: the screen is the largest use of the battery in a recording. */
    var keepScreenOn: Boolean
        get() = prefs.getBoolean("keep_screen_on", false)
        set(value) = prefs.edit().putBoolean("keep_screen_on", value).apply()

    /** A sentence at every kilometre or mile (TDD-0022). Off by default. */
    var voiceCues: Boolean
        get() = prefs.getBoolean("voice_cues", false)
        set(value) = prefs.edit().putBoolean("voice_cues", value).apply()
}

/**
 * The moving time to show [sinceFixMs] after the last fix: the clock goes on between two fixes while the person moves.
 * Only for the eye: the stored time is the one of the metrics, and the next fix brings the screen back to it.
 */
internal fun shownMovingMs(
    state: ActivityState,
    metrics: ActivitySnapshot,
    sinceFixMs: Long,
): Long {
    val moving = state == ActivityState.RECORDING && metrics.currentSpeedMps >= STATIONARY_SPEED_MPS
    return metrics.movingMs + if (moving) sinceFixMs.coerceAtLeast(0) else 0
}

/** The pace of a split in seconds per kilometre, whatever its unit: what [UnitFormat.pace] takes. */
internal fun splitPaceSecPerKm(split: SplitCue): Double = split.splitMovingMs / split.unitM

/** The screen of an activity in progress (TDD-0015 U2). */
@Composable
internal fun LiveScreen(
    app: AverynApplication,
    snapshot: LiveSnapshot,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onAskFinish: () -> Unit,
    onFinish: () -> Unit,
) {
    val format = UnitFormat(app.units)
    val paused = snapshot.state == ActivityState.PAUSED
    val outdoor =
        app.recorder
            .currentMetadata()
            ?.sport
            ?.usesLocation != false
    // The metrics change with a fix, not with a heart rate: this is when the last fix came.
    val fixAtMs = remember(snapshot.metrics) { SystemClock.elapsedRealtime() }
    var nowMs by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMs = SystemClock.elapsedRealtime()
            delay(1_000)
        }
    }
    val bpm = freshBpm(snapshot, nowMs)
    var maxHrBpm by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(Unit) { maxHrBpm = app.history().localProfile().maxHrBpm }

    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (outdoor) Chip(gpsLabel(snapshot, nowMs - fixAtMs))
            if (app.sensorPrefs.chosen != null) {
                val status by app.sensor.status.collectAsState()
                val connected = status.state == SensorState.STREAMING
                Chip(stringResource(if (connected) R.string.live_sensor_on else R.string.live_sensor_off))
            }
            if (paused) Chip(stringResource(R.string.live_paused))
        }
        // An electrode that came off is worth knowing now, not on the page of the finished activity.
        if (app.sensorPrefs.chosen?.isBand == true) {
            val status by app.sensor.status.collectAsState()
            BandProblems(status)
        }
        Metric(
            stringResource(if (outdoor) R.string.live_moving_time else R.string.live_recording_time),
            formatDuration(shownMovingMs(snapshot.state, snapshot.metrics, nowMs - fixAtMs)),
            hero = true,
        )
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (outdoor) {
                Metric(stringResource(R.string.live_distance), format.distance(snapshot.metrics.distanceM))
                val pace = snapshot.metrics.paceSecPerKm?.let { format.pace(it) } ?: "—"
                Metric(stringResource(R.string.live_pace), pace)
            }
            if (bpm != null) {
                val zone = maxHrBpm?.let { stringResource(R.string.live_zone, heartRateZoneOf(bpm, it)) }
                val label = listOfNotNull(stringResource(R.string.live_heart_rate), zone).joinToString(" · ")
                Metric(label, "$bpm", heart = true)
            }
            snapshot.lastSplit?.let { split ->
                val label = if (split.unitM > 1_000) R.string.live_last_mile else R.string.live_last_km
                Metric(stringResource(label, split.index), format.pace(splitPaceSecPerKm(split)))
            }
        }
        Button(
            onClick = if (paused) onResume else onPause,
            modifier = Modifier.fillMaxWidth().heightIn(min = 88.dp),
        ) {
            Text(
                stringResource(if (paused) R.string.resume else R.string.pause),
                style = MaterialTheme.typography.headlineMedium,
            )
        }
        HoldToFinish(onAskFinish, onFinish)
        VoiceSwitch(app)
        if (app.voiceMissing) Text(stringResource(R.string.voice_missing))
        if (app.voiceSilenced) Text(stringResource(R.string.voice_silenced))
        KeepScreenOn(app)
    }
}

private fun freshBpm(
    snapshot: LiveSnapshot,
    nowMs: Long,
): Int? = snapshot.heartRate?.takeIf { it.bpm > 0 && nowMs - it.elapsedRealtimeMs < SIGNAL_OLD_MS }?.bpm

@Composable
private fun gpsLabel(
    snapshot: LiveSnapshot,
    sinceFixMs: Long,
): String {
    val lost = snapshot.state == ActivityState.RECORDING && sinceFixMs > SIGNAL_OLD_MS
    return stringResource(
        when {
            lost -> R.string.live_gps_lost
            snapshot.quality.grade == QualityGrade.GOOD -> R.string.live_gps_good
            snapshot.quality.grade == QualityGrade.FAIR -> R.string.live_gps_fair
            snapshot.quality.grade == QualityGrade.POOR -> R.string.live_gps_poor
            else -> R.string.live_gps_unknown
        },
    )
}

@Composable
private fun Chip(text: String) {
    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceVariant) {
        Text(text, Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.labelLarge)
    }
}

/** A number under its name, read together by a screen reader. The size follows the text size of the phone. */
@Composable
private fun Metric(
    label: String,
    value: String,
    hero: Boolean = false,
    heart: Boolean = false,
) {
    Column(Modifier.semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value,
            style = if (hero) MaterialTheme.typography.displayLarge else MaterialTheme.typography.displaySmall,
            color = if (heart) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/**
 * Held for a second it ends the activity; a short tap, or the action of a screen reader, asks first. Both ways need two
 * decisions, so neither a pocket nor a drop of rain ends an activity.
 */
@Composable
private fun HoldToFinish(
    onAsk: () -> Unit,
    onFinish: () -> Unit,
) {
    val ask by rememberUpdatedState(onAsk)
    val finish by rememberUpdatedState(onFinish)
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.error,
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    onClick {
                        ask()
                        true
                    }
                }.pointerInput(Unit) {
                    detectTapGestures(
                        onPress = {
                            when (withTimeoutOrNull(HOLD_TO_FINISH_MS) { tryAwaitRelease() }) {
                                null -> finish()
                                true -> ask()
                                false -> Unit // the finger moved away: a scroll, not a press
                            }
                        },
                    )
                },
    ) {
        Box(Modifier.padding(16.dp), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.live_finish), style = MaterialTheme.typography.titleLarge)
        }
    }
}

@Composable
private fun KeepScreenOn(app: AverynApplication) {
    val view = LocalView.current
    val prefs = remember { RecordPrefs(app) }
    var on by remember { mutableStateOf(prefs.keepScreenOn) }
    DisposableEffect(on) {
        view.keepScreenOn = on
        onDispose { view.keepScreenOn = false }
    }
    SwitchRow(stringResource(R.string.live_keep_screen_on), on) {
        on = it
        prefs.keepScreenOn = it
    }
}

/** The voice of the recording; a change holds from the next kilometre or mile. */
@Composable
internal fun VoiceSwitch(app: AverynApplication) {
    val prefs = remember { RecordPrefs(app) }
    var on by remember { mutableStateOf(prefs.voiceCues) }
    val label = if (app.units == UnitSystem.IMPERIAL) R.string.voice_every_mile else R.string.voice_every_km
    SwitchRow(stringResource(label), on) {
        on = it
        prefs.voiceCues = it
        app.voiceMissing = false
        app.voiceSilenced = false
    }
}

/** A setting of one line: the whole line is the target, and a screen reader reads the name with the state. */
@Composable
internal fun SwitchRow(
    label: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null)
    }
}
