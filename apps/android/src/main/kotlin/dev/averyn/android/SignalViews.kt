package dev.averyn.android

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import dev.averyn.analysis.SynapseRecording
import dev.averyn.android.ble.SensorState
import dev.averyn.api.SynapseGapDto
import dev.averyn.api.SynapseRawDto
import dev.averyn.api.SynapseWindowDto
import dev.averyn.client.SignalRange
import dev.averyn.client.formatDuration
import dev.averyn.sensors.LiveSignal
import dev.averyn.sensors.SYNAPSE_FEATURE_CHARACTERISTIC_UUID
import dev.averyn.sensors.SYNAPSE_RESEARCH_CHARACTERISTIC_UUIDS
import dev.averyn.sensors.SynapseFrameResult
import dev.averyn.sensors.SynapseRawStream
import dev.averyn.sensors.parseSynapseFeatureFrame
import dev.averyn.tracking.SynapseSidecarKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** How often the live lines are drawn again. */
private const val LIVE_REDRAW_MS = 100L

/** Buckets asked for a screen: about two per pixel of a phone held upright. */
private const val WINDOW_POINTS = 600

/** The rows of the list of holes: past them the count says it. */
private const val GAPS_LISTED = 20

private val LIVE_STREAMS = listOf(SynapseRawStream.ECG, SynapseRawStream.PPG)

/**
 * The signals of the band as they arrive, to see whether it sits well before recording: nothing is stored. The raw
 * streams need their consent like everywhere (ADR-0030); the connection ends with the page.
 */
@Composable
internal fun LiveSignalsPage(app: AverynApplication) {
    if ("raw_signals" !in app.consents.granted) {
        Text(stringResource(R.string.live_signals_need_consent))
        return
    }
    val signals = remember { LIVE_STREAMS.associateWith(::LiveSignal) }
    var quality by remember { mutableStateOf<Double?>(null) }
    var leadOff by remember { mutableStateOf(false) }
    var drawnAt by remember { mutableLongStateOf(0L) }
    val status by app.sensor.status.collectAsState()
    PreviewWhileVisible(app, signals = true)
    LaunchedEffect(Unit) {
        app.sensor.live.collect { (uuid, data) ->
            signals.forEach { (stream, live) ->
                if (SYNAPSE_RESEARCH_CHARACTERISTIC_UUIDS[stream] == uuid) live.onNotify(data)
            }
            if (uuid == SYNAPSE_FEATURE_CHARACTERISTIC_UUID) {
                (parseSynapseFeatureFrame(data) as? SynapseFrameResult.Frame)?.frame?.let {
                    quality = it.ppgQuality
                    leadOff = it.leadOff
                }
            }
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(LIVE_REDRAW_MS)
            drawnAt += LIVE_REDRAW_MS
        }
    }

    Text(stringResource(R.string.live_signals_text))
    Text(sensorStateText(status))
    if (status.state == SensorState.LOST) {
        Button(
            onClick = { app.sensor.startPreview(signals = true) },
        ) { Text(stringResource(R.string.sensors_try_again)) }
    }
    status.bpm?.let { Text(stringResource(R.string.sensors_bpm, it), style = MaterialTheme.typography.headlineMedium) }
    if (leadOff) Text(stringResource(R.string.live_signals_lead_off))
    quality?.let { Text(stringResource(R.string.live_signals_quality, (it * 100).roundToInt())) }
    signals.forEach { (stream, live) ->
        val name = stringResource(streamName(stream.wireName))
        Text(name, style = MaterialTheme.typography.titleMedium)
        val silent = status.state == SensorState.STREAMING && live.frames == 0
        if (silent) Text(stringResource(R.string.live_signals_silent))
        val color = MaterialTheme.colorScheme.primary
        Canvas(Modifier.fillMaxWidth().height(120.dp).clearAndSetSemantics {}) {
            // its name is the text above
            drawnAt // read here, so that only the drawing runs again and not the whole page
            val values = live.values()
            val known = values.filterNotNull()
            if (known.isEmpty()) return@Canvas
            val low = known.min()
            val span = (known.max() - low).coerceAtLeast(1)

            fun at(
                i: Int,
                v: Int,
            ) = Offset(i * size.width / (values.size - 1), size.height * (1f - (v - low).toFloat() / span))
            for (i in 1 until values.size) {
                val before = values[i - 1] ?: continue
                val after = values[i] ?: continue
                drawLine(color, at(i - 1, before), at(i, after), strokeWidth = 2f)
            }
        }
    }
    Text(stringResource(R.string.band_not_medical), style = MaterialTheme.typography.bodySmall)
}

/**
 * The raw signals recorded with an activity, from the file of this phone. One stream at a time is held in memory
 * ([SynapseRecording.read]); every bucket is drawn from its lowest to its highest value, so no peak is lost at any zoom.
 * The holes are breaks in the line and rows of a list.
 */
@Composable
internal fun RecordedSignals(
    app: AverynApplication,
    activityId: String,
    raw: SynapseRawDto,
) {
    var open by remember(activityId) { mutableStateOf(false) }
    if (!open) {
        TextButton(onClick = { open = true }) { Text(stringResource(R.string.signals_open)) }
        return
    }
    val streams = raw.streams.filter { it.values > 0 }
    val first = streams.firstOrNull()?.stream ?: return
    var stream by remember(activityId) { mutableStateOf(first) }
    val total = raw.durationMs.toDouble().coerceAtLeast(1.0)
    var range by remember(activityId) { mutableStateOf(SignalRange(0.0, total)) }
    var recording by remember(activityId, stream) { mutableStateOf<SynapseRecording?>(null) }
    var window by remember(activityId, stream) { mutableStateOf<SynapseWindowDto?>(null) }
    var failed by remember(activityId, stream) { mutableStateOf(false) }
    val wire = SynapseRawStream.entries.first { it.wireName == stream }
    LaunchedEffect(activityId, stream) {
        recording =
            withContext(Dispatchers.IO) {
                runCatching {
                    SynapseRecording.read(app.store.readSynapse(activityId, SynapseSidecarKind.RAW), keep = setOf(wire))
                }.getOrNull()
            }
        failed = recording == null
    }
    LaunchedEffect(recording, range) {
        val read = recording ?: return@LaunchedEffect
        window =
            withContext(Dispatchers.Default) {
                read.window(wire, range.fromMs.toLong(), range.toMs.toLong(), WINDOW_POINTS)
            }
    }

    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        streams.forEach {
            FilterChip(it.stream == stream, { stream = it.stream }, { Text(stringResource(streamName(it.stream))) })
        }
    }
    if (failed) Text(stringResource(R.string.signals_failed))
    val shown = window
    if (shown == null) {
        if (!failed) Text(stringResource(R.string.signals_loading))
        return
    }
    shown.channels.forEachIndexed { i, channel ->
        SignalLine(shown, i, "${stringResource(streamName(stream))} · ${channel.name} (${channel.unit})")
    }
    val at = "${formatDuration(range.fromMs.toLong())} – ${formatDuration(range.toMs.toLong())}"
    Text(stringResource(R.string.signals_shown, at, formatSpan(range.toMs - range.fromMs)))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { range = range.moved(-0.5, total) }) { Text(stringResource(R.string.signals_back)) }
        Button(onClick = { range = range.moved(0.5, total) }) { Text(stringResource(R.string.signals_forward)) }
        Button(onClick = { range = range.zoomed(0.25, total) }) { Text(stringResource(R.string.signals_closer)) }
        Button(onClick = { range = range.zoomed(4.0, total) }) { Text(stringResource(R.string.signals_farther)) }
    }
    GapList(shown.gaps)
}

/** "2.5 s" or "350 ms": the span on the screen, where minutes would say nothing about a heartbeat. */
internal fun formatSpan(ms: Double): String = if (ms < 1_000) "${ms.roundToInt()} ms" else "%.1f s".format(ms / 1_000)

@Composable
private fun SignalLine(
    window: SynapseWindowDto,
    channel: Int,
    label: String,
) {
    val color = MaterialTheme.colorScheme.primary
    Column {
        Text(label, style = MaterialTheme.typography.bodySmall)
        Canvas(Modifier.fillMaxWidth().height(140.dp).clearAndSetSemantics {}) {
            // its name is the text above
            val low = window.segments.mapNotNull { s -> s.min[channel].filterNotNull().minOrNull() }.minOrNull()
            val high = window.segments.mapNotNull { s -> s.max[channel].filterNotNull().maxOrNull() }.maxOrNull()
            if (low == null || high == null) return@Canvas
            val height = (high - low).takeIf { it > 0 } ?: 1.0
            val width = (window.toMs - window.fromMs).coerceAtLeast(1).toDouble()

            fun x(ms: Double) = ((ms - window.fromMs) / width * size.width).toFloat()

            fun y(v: Double) = (size.height * (1 - (v - low) / height)).toFloat()
            for (segment in window.segments) {
                var previous: Offset? = null
                segment.min[channel].forEachIndexed { i, bottom ->
                    val top = segment.max[channel][i]
                    if (bottom == null || top == null) {
                        previous = null
                        return@forEachIndexed
                    }
                    val here = x(segment.t0Ms + (i + 0.5) * segment.bucketMs)
                    previous?.let { drawLine(color, it, Offset(here, y(top)), strokeWidth = 2f) }
                    drawLine(color, Offset(here, y(top)), Offset(here, y(bottom)), strokeWidth = 2f)
                    previous = Offset(here, y(bottom))
                }
            }
        }
    }
}

/** The holes of what is on the screen, for whoever cannot see the breaks of the line. */
@Composable
private fun GapList(gaps: List<SynapseGapDto>) {
    if (gaps.isEmpty()) {
        Text(stringResource(R.string.signals_no_gaps))
        return
    }
    gaps.take(GAPS_LISTED).forEach {
        val reason =
            stringResource(
                when (it.reason) {
                    "lost_frames" -> R.string.gap_lost
                    "device_dropped" -> R.string.gap_dropped
                    "restart" -> R.string.gap_restart
                    else -> R.string.gap_reconnect
                },
            )
        Text("${formatDuration(it.tMs)} · ${formatSpan(it.durMs.toDouble())} · $reason")
    }
    if (gaps.size > GAPS_LISTED) Text(stringResource(R.string.gap_more, gaps.size - GAPS_LISTED))
}
