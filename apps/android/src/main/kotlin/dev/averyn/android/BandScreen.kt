package dev.averyn.android

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.averyn.api.SynapseRawStreamDto
import dev.averyn.api.SynapseSummaryDto
import dev.averyn.client.bandNumbersOf
import dev.averyn.client.bandSummaryOf
import dev.averyn.client.formatDuration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * What the band recorded during an activity, from the files of this phone: nothing is drawn for an activity without one.
 * Imported data, shown as "via Synapse" and never mixed into the numbers of the activity (ADR-0014).
 */
@Composable
internal fun BandSection(
    app: AverynApplication,
    activityId: String,
) {
    val granted = app.consents.granted
    var found by remember(activityId) { mutableStateOf<Pair<SynapseSummaryDto, Long>?>(null) }
    LaunchedEffect(activityId, granted) {
        found =
            withContext(Dispatchers.IO) {
                // A file that cannot be read is no summary, never a crash of the page around it.
                runCatching {
                    val recordingMs = app.store.readLocalSummary(activityId)?.let { it.elapsedMs - it.pausedMs } ?: 0L
                    bandSummaryOf(app.store, activityId, granted)?.let { it to recordingMs }
                }.getOrNull()
            }
    }
    val (summary, recordingMs) = found ?: return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(R.string.band_section),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
        )
        app.store.metadataOf(activityId)?.let { meta ->
            val about = listOfNotNull(meta.sensorMaker, meta.sensorModel, meta.sensorFirmware).joinToString(" ")
            if (about.isNotEmpty()) Text(about, style = MaterialTheme.typography.bodySmall)
        }
        bandNumbersOf(summary, recordingMs)?.let { band ->
            Text(stringResource(R.string.band_covered, band.coveredPercent))
            band.quality?.let { Text(stringResource(R.string.band_quality, (it * 100).roundToInt())) }
            val start = band.batteryStart
            val end = band.batteryEnd
            if (start != null && end != null) Text(stringResource(R.string.band_battery, start, end))
            if (band.lostFrames > 0) Text(stringResource(R.string.band_lost, band.lostFrames))
            if (band.interruptions > 0) Text(stringResource(R.string.band_interrupted, band.interruptions))
        }
        summary.raw?.let { raw ->
            raw.streams.forEach { Text(streamLine(it)) }
            RecordedSignals(app, activityId, raw)
        }
        Text(stringResource(R.string.band_not_medical), style = MaterialTheme.typography.bodySmall)
    }
}

/** "ECG · 1:00:02 · 4 frames lost". */
@Composable
private fun streamLine(stream: SynapseRawStreamDto): String =
    listOfNotNull(
        stringResource(streamName(stream.stream)),
        formatDuration((stream.endMs - stream.startMs).coerceAtLeast(0)),
        stringResource(R.string.band_lost, stream.lostFrames).takeIf { stream.lostFrames > 0 },
    ).joinToString(" · ")

internal fun streamName(stream: String): Int =
    when (stream) {
        "ecg" -> R.string.stream_ecg
        "ppg" -> R.string.stream_ppg
        "ppg_green" -> R.string.stream_ppg_green
        "acc" -> R.string.stream_acc
        "gyro" -> R.string.stream_gyro
        "mag" -> R.string.stream_mag
        else -> R.string.stream_power
    }
