package dev.averyn.client

import dev.averyn.analysis.FeatureConsent
import dev.averyn.analysis.SynapseRecording
import dev.averyn.analysis.buildFeatures
import dev.averyn.api.SynapseSummaryDto
import dev.averyn.tracking.ActivityStore
import dev.averyn.tracking.SynapseSidecarKind

/**
 * What a Synapse band recorded during an activity, from the files of this phone: the same reader and the same numbers as
 * `GET /v1/activities/{id}/synapse`, with no account and no network. Null when the band left nothing here.
 *
 * It reads whole files, so call it off the main thread. [granted] are the consents of the phone (ADR-0043): a field of a
 * scope that is not among them is null, whatever the file says.
 */
fun bandSummaryOf(
    store: ActivityStore,
    activityId: String,
    granted: Set<String>,
): SynapseSummaryDto? {
    fun file(
        kind: SynapseSidecarKind,
        scope: String,
    ) = if (scope in granted && store.hasSynapse(activityId, kind)) store.readSynapse(activityId, kind) else null

    val features = file(SynapseSidecarKind.FEATURES, "signal_quality")
    val raw = file(SynapseSidecarKind.RAW, "raw_signals")
    if (features == null && raw == null) return null
    val consent =
        FeatureConsent(stress = false, rr = "rr_recording" in granted, bandHrv = "hrv_analysis" in granted)
    return SynapseSummaryDto(
        clientActivityId = activityId,
        features = features?.let { buildFeatures(it, consent) },
        raw = raw?.let { SynapseRecording.read(it, keep = emptySet()).summary() },
    )
}

/** The band's derived values in a few numbers; null where it gave none. */
data class BandNumbers(
    /** The average of the optical signal quality, 0.0 to 1.0. */
    val quality: Double?,
    /** How much of the recording has a frame of the band: the losses and the disconnections are the rest. */
    val coveredPercent: Int,
    val batteryStart: Int?,
    val batteryEnd: Int?,
    val lostFrames: Int,
    /** Times the link dropped, or the band started again. */
    val interruptions: Int,
)

fun bandNumbersOf(
    summary: SynapseSummaryDto,
    recordingMs: Long,
): BandNumbers? {
    val f = summary.features ?: return null
    val quality = f.ppgQuality.filterNotNull()
    return BandNumbers(
        quality = if (quality.isEmpty()) null else quality.average(),
        // One frame a second, by contract.
        coveredPercent = if (recordingMs <= 0) 0 else (f.frames * 100_000L / recordingMs).coerceIn(0, 100).toInt(),
        batteryStart = f.batteryPercent.firstOrNull { it != null },
        batteryEnd = f.batteryPercent.lastOrNull { it != null },
        lostFrames = f.lostFrames,
        interruptions = f.gaps.count { it.reason == "restart" || it.reason == "reconnect" },
    )
}
