package dev.averyn.android

import androidx.activity.compose.BackHandler
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import dev.averyn.client.FinishedSummary
import dev.averyn.client.SummaryPlace
import dev.averyn.client.SummarySplit
import dev.averyn.client.UnitFormat
import dev.averyn.client.finishedSummaryOf
import dev.averyn.client.formatDuration
import dev.averyn.client.toPlace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.time.Instant
import java.util.Date

/**
 * The summary shown when an activity ends (TDD-0015 U4): read from its file on the phone, so it needs no account and
 * no network. The diagnostics of the campaign are not here: they stay in the export of the Activities tab.
 */
@Composable
internal fun SummaryScreen(
    app: AverynApplication,
    activityId: String,
    onDone: () -> Unit,
) {
    var summary by remember(activityId) { mutableStateOf<FinishedSummary?>(null) }
    var place by remember(activityId) { mutableStateOf(SummaryPlace.ONLY_ON_PHONE) }
    var unreadable by remember(activityId) { mutableStateOf(false) }
    var sharing by rememberSaveable { mutableStateOf(false) }
    val format = UnitFormat(app.units)

    LaunchedEffect(activityId) {
        val zones = app.history().privacyZones()
        // The whole file is read again: off the main thread.
        summary = withContext(Dispatchers.IO) { finishedSummaryOf(app.store, activityId, zones, syncState = null) }
        unreadable = summary == null
        // The upload starts when the activity ends: follow it until it has an answer.
        do {
            val state =
                app
                    .history()
                    .deviceData()
                    .find { it.activityId == activityId }
                    ?.syncState
            place = state.toPlace(app.auth.isSignedIn)
            delay(3_000)
        } while (place == SummaryPlace.WAITING)
    }
    BackHandler(onBack = onDone)

    if (summary != null && app.store.isSimulated(activityId)) Text(stringResource(R.string.summary_simulated))
    summary?.let { SummaryNumbers(it, format, place, app.auth.mapStyleUrl) }
    if (unreadable) Text(stringResource(R.string.summary_unreadable))
    summary?.let { BandSection(app, it.activityId) }
    summary?.let {
        // The card is about a distance and a route.
        if (it.sport.usesLocation) Button(onClick = { sharing = true }) { Text(stringResource(R.string.card_title)) }
        if (sharing) ShareCardDialog(it, format, app.auth.mapStyleUrl, onClose = { sharing = false })
    }
    Button(onClick = onDone) { Text(stringResource(R.string.summary_done)) }
}

@Composable
private fun SummaryNumbers(
    summary: FinishedSummary,
    format: UnitFormat,
    place: SummaryPlace,
    mapStyleUrl: String?,
) {
    Text(defaultTitle(summary.sport.name, Instant.ofEpochMilli(summary.startedAtMs).toString()))
    Text(DateFormat.getDateTimeInstance().format(Date(summary.startedAtMs)))
    // The numbers of a track do not exist for an indoor activity (ADR-0044): left out, never written as zero.
    val main = if (summary.sport.usesLocation) format.distance(summary.distanceM) else formatDuration(summary.movingMs)
    Text(main, style = MaterialTheme.typography.displayLarge)
    Text(
        stringResource(
            R.string.summary_time,
            formatDuration(summary.movingMs),
            formatDuration(summary.elapsedMs),
        ),
    )
    summary.paceSecPerKm?.let { Text(stringResource(R.string.pace_value, format.pace(it))) }
    summary.avgHrBpm?.let { Text(stringResource(R.string.summary_heart_rate, it)) }

    summary.route?.let { TrackMapView(it, mapStyleUrl) }
    if (summary.routeHidden) Text(stringResource(R.string.summary_route_hidden))

    if (summary.splits.isNotEmpty()) Text(stringResource(R.string.splits))
    val partial = stringResource(R.string.partial)
    summary.splits.forEach { Text(splitLine(it, format, partial)) }

    if (summary.sport.usesLocation) Text(stringResource(R.string.summary_quality, summary.qualityGrade))
    if (summary.samplesLost > 0) Text(stringResource(R.string.summary_lost, summary.samplesLost))
    Text(
        stringResource(
            when (place) {
                SummaryPlace.ONLY_ON_PHONE -> R.string.summary_only_here
                SummaryPlace.WAITING -> R.string.summary_waiting
                SummaryPlace.SYNCED -> R.string.summary_synced
                SummaryPlace.TROUBLE -> R.string.summary_trouble
            },
        ),
    )
}

/** One split as a line of text; what is not there (pace, heart rate) is left out, never written as zero. */
internal fun splitLine(
    split: SummarySplit,
    format: UnitFormat,
    partial: String,
): String =
    listOfNotNull(
        "${split.index}",
        format.distance(split.lengthM),
        formatDuration(split.movingMs),
        split.paceSecPerKm?.let { format.pace(it) },
        split.avgHrBpm?.let { "$it bpm" },
        partial.takeIf { split.partial },
    ).joinToString(" · ")
