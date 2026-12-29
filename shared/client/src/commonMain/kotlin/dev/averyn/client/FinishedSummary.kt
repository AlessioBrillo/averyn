package dev.averyn.client

import dev.averyn.analysis.ActivityAnalysis
import dev.averyn.analysis.analyzeActivity
import dev.averyn.analysis.heartRateZones
import dev.averyn.analysis.hidingZones
import dev.averyn.api.PrivacyZones
import dev.averyn.api.Track
import dev.averyn.api.TrackGeometry
import dev.averyn.domain.ActivityState
import dev.averyn.domain.LocationSample
import dev.averyn.domain.Sport
import dev.averyn.sensors.HeartRateSample
import dev.averyn.tracking.ActivityStore
import dev.averyn.tracking.replay

/** Where a finished activity is, in the words of the summary (TDD-0015 U4). */
enum class SummaryPlace {
    /** Only on this phone: no account, or the server does not have it (any more). */
    ONLY_ON_PHONE,

    /** Waiting for the next upload attempt, or uploading. */
    WAITING,

    /** The server has it. */
    SYNCED,

    /** An upload failed: the file stays on the phone. */
    TROUBLE,
}

/** The place an activity is in, from its sync state; null (never queued, no account) is "only on this phone". */
fun HistorySyncState?.toPlace(): SummaryPlace =
    when (this) {
        null, HistorySyncState.LOCAL_ONLY, HistorySyncState.DELETED_ON_SERVER, HistorySyncState.KEPT_LOCAL ->
            SummaryPlace.ONLY_ON_PHONE
        HistorySyncState.QUEUED, HistorySyncState.UPLOADING -> SummaryPlace.WAITING
        HistorySyncState.SYNCED -> SummaryPlace.SYNCED
        HistorySyncState.FAILED_RETRYABLE, HistorySyncState.SERVER_FULL, HistorySyncState.FAILED_PERMANENT ->
            SummaryPlace.TROUBLE
    }

/** [toPlace] for a phone that may have no session: nothing waits for an upload that cannot start. */
fun HistorySyncState?.toPlace(signedIn: Boolean): SummaryPlace =
    toPlace().let { if (it == SummaryPlace.WAITING && !signedIn) SummaryPlace.ONLY_ON_PHONE else it }

/** One kilometre (five for a ride) of the summary. */
data class SummarySplit(
    val index: Int,
    val lengthM: Double,
    val movingMs: Long,
    val avgSpeedMps: Double,
    /** Seconds per kilometre; null when the split has no distance or no moving time. */
    val paceSecPerKm: Double?,
    val avgHrBpm: Int?,
    /** The last split, shorter than the others because the activity ended before the boundary. */
    val partial: Boolean,
)

/**
 * What the summary right after an activity shows (TDD-0015 U4), computed on the phone from the file of the
 * activity, so it works with no account and no network. The numbers are the shared replay's and the shared
 * analyzer's: the server computes the same ones from the same file.
 */
data class FinishedSummary(
    val activityId: String,
    val sport: Sport,
    val startedAtMs: Long,
    val distanceM: Double,
    val elapsedMs: Long,
    val movingMs: Long,
    val paceSecPerKm: Double?,
    /** Null when there was no heart rate. */
    val avgHrBpm: Int?,
    val qualityGrade: String,
    /** Stored lines that could not be used; counted, never silent. */
    val samplesLost: Int,
    val splitLengthM: Double,
    val splits: List<SummarySplit>,
    /** The route with the privacy zones applied; null when there is no usable track left. */
    val route: TrackMap?,
    /** The same cut route as `[longitude, latitude]` lines, for [routeDrawing]; a hidden stretch is a gap between two. */
    val routeLines: List<List<List<Double>>>,
    /** True when a zone hid part of the route: the screen says so, and never says where. */
    val routeHidden: Boolean,
    val place: SummaryPlace,
    /** The whole analysis the server would compute: splits, curves and, with a maximum heart rate, the zones. */
    val analysis: ActivityAnalysis,
)

/**
 * The summary of a finished activity, or null when its file cannot be replayed (an unreadable activity has no
 * numbers to show).
 *
 * It reads the whole file, so call it off the main thread. [zones] are the ones of the phone
 * ([HistoryRepository.privacyZones]); the recorded samples are never touched, only the route is cut.
 */
fun finishedSummaryOf(
    store: ActivityStore,
    activityId: String,
    zones: PrivacyZones,
    syncState: HistorySyncState?,
    maxHrBpm: Int? = null,
): FinishedSummary? {
    val segments = mutableListOf<MutableList<LocationSample>>()
    val heartRate = mutableListOf<HeartRateSample>()
    val replayed =
        runCatching {
            replay(
                store,
                activityId,
                onMeteredSample = { sample ->
                    if (segments.isEmpty()) segments += mutableListOf<LocationSample>()
                    segments.last() += sample
                },
                onHeartRate = { sample, state -> if (state == ActivityState.RECORDING) heartRate += sample },
                onRecordingStart = { segments += mutableListOf<LocationSample>() },
            )
        }.getOrNull() ?: return null
    val totals = replayed.metrics.snapshot()
    val sport = replayed.metadata.sport
    val analysis = analyzeActivity(sport, segments.map { it.toList() }, heartRate, totals)
    val recordingMs = (totals.elapsedMs - totals.pausedMs).coerceAtLeast(0L)
    val hrSnapshot = if (replayed.hasHeartRate) replayed.heartRate.snapshot(recordingMs) else null
    val avgHr = hrSnapshot?.avgHrBpm ?: 0
    val grade = replayed.quality.build().grade

    val lines =
        segments
            .map { line -> line.map { listOf(it.longitude, it.latitude) } }
            .filter { it.isNotEmpty() }
    val full = Track(geometry = if (lines.isEmpty()) null else TrackGeometry(coordinates = lines))
    val cut = full.hidingZones(zones.zones)
    val hidden = zones.zones.isNotEmpty() && cut.pointCount() < full.pointCount()

    return FinishedSummary(
        activityId = activityId,
        sport = sport,
        startedAtMs = replayed.metadata.startedAtMs,
        distanceM = totals.distanceM,
        elapsedMs = totals.elapsedMs,
        movingMs = totals.movingMs,
        paceSecPerKm = totals.paceSecPerKm,
        avgHrBpm = avgHr.takeIf { it > 0 },
        qualityGrade = grade.name,
        samplesLost = replayed.recordLosses.values.sum(),
        splitLengthM = analysis.splitLengthM,
        splits =
            analysis.splits.map {
                SummarySplit(
                    index = it.index,
                    lengthM = it.endDistanceM - it.startDistanceM,
                    movingMs = it.movingMs,
                    avgSpeedMps = it.avgSpeedMps,
                    paceSecPerKm = if (it.avgSpeedMps > 0.0) 1000.0 / it.avgSpeedMps else null,
                    avgHrBpm = it.avgHrBpm,
                    partial = it.partial,
                )
            },
        route = trackMapOf(cut),
        routeLines = cut.geometry?.coordinates.orEmpty(),
        routeHidden = hidden,
        place = syncState.toPlace(),
        analysis =
            analysis.series.heartRate.timeAtBpm.let { histogram ->
                if (maxHrBpm == null || maxHrBpm <= 0 || histogram.timeMs.isEmpty()) {
                    analysis
                } else {
                    analysis.copy(heartRateZones = heartRateZones(histogram, maxHrBpm))
                }
            },
    )
}

private fun Track.pointCount(): Int = geometry?.coordinates?.sumOf { it.size } ?: 0
