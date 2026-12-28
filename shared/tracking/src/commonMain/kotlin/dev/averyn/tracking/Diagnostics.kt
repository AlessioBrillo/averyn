package dev.averyn.tracking

import dev.averyn.domain.ActivityState
import dev.averyn.domain.Reason
import dev.averyn.domain.Sport
import dev.averyn.metrics.ActivitySnapshot
import dev.averyn.metrics.DISTANCE_ALGORITHM_VERSION
import dev.averyn.metrics.DistanceCandidates
import dev.averyn.metrics.SPEED_ALGORITHM_VERSION
import dev.averyn.metrics.TIME_ALGORITHM_VERSION
import dev.averyn.sensors.SynapseProblem
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Format version stamped on every [DiagnosticsReport]. TDD-0001 F8/§5.4, Q5; v2 adds the TDD-0006 §5.5 fields;
 * v3 lets the accuracy percentage be null (quality-v2: an accuracy that was never measured); v4 keeps the
 * counters of `droppedInputs` across a kill (they were rebuilt as an empty map) and adds the reasons
 * `INVALID_HEART_RATE` and `STORAGE_WRITE_FAILED`; v5 adds `locationGaps` (the fix gaps over 10 s inside the
 * recording intervals) and `heartRate` (average, maximum, coverage and gaps of the strap), which the device
 * matrix rows S2, S15 and S25 are measured with; v6 adds, next to the report, the `processExits` of the export
 * (why the app's process ended, Android 11+), which the report itself does not carry; v7 adds, there too, the
 * `gpxCheck` (the app wrote the GPX of the activity and read it back), so that nobody has to send their route (S1);
 * v8 adds, there too, the `distances` (what `distance-v2` could be, S59); v9 adds the reason `BAND_FILE_FULL` and
 * counts the frames of a Synapse band that could not be stored; v10 adds `band`, the counts of what the band said
 * about itself.
 */
const val DIAGNOSTICS_FORMAT_VERSION = "diagnostics-v10"

/**
 * Aggregate quality/battery report for one completed activity (TDD-0001 F8), built by [ActivityRecorder]
 * from counters it already keeps while live-recording or replaying during [ActivityRecorder.recover] — no
 * second pass over raw samples. Carries no coordinates or device identifiers (docs/privacy/data-classification.md).
 */
@Serializable
data class DiagnosticsReport(
    val formatVersion: String,
    val activityId: String,
    val sport: Sport,
    val startedAtMs: Long,
    val totalSamples: Int,
    val recordingSamples: Int,
    val recordLosses: Map<RecordLossReason, Int>,
    /** How many times this activity was recovered after a kill/crash/reboot (F4), across all app runs. */
    val recoveries: Int,
    val distanceM: Double,
    val elapsedMs: Long,
    val movingMs: Long,
    val pausedMs: Long,
    val quality: QualityReport,
    val batteryStartPercent: Int?,
    val batteryEndPercent: Int?,
    /**
     * (start − end) / elapsed hours. Null without at least two battery readings. Only meaningful for a run
     * with no charging and no [recoveries] (an app restart resets what "start" means for this number) — the
     * tester judges that from the fields above, same device-matrix row.
     */
    val batteryDrainPercentPerHour: Double?,
    /** `distance-v1`, `time-v1`, ...: which algorithms produced the numbers above (a matrix row must name them). */
    val algorithms: AlgorithmVersions,
    val stationaryMs: Long,
    /** Wall-clock time of the last thing that happened to the activity, or null before any event. */
    val endedAtMs: Long?,
    /** Inputs the recorder could not use, by reason (F5). Store-line losses are in [recordLosses]. */
    val droppedInputs: Map<DroppedInputReason, Int>,
    /** One entry per recovery, in order: what was lost to the interruption (TDD-0006 §5.5). */
    val recoveryGaps: List<RecoveryGap>,
    /** The state timeline with reasons, on the continuous (effective) clock. */
    val events: List<TimelineEvent>,
    /** Gaps between consecutive fixes inside one recording interval (v5). */
    val locationGaps: SignalGaps,
    /** The strap's numbers; null when no heart-rate sample was recorded (v5). */
    val heartRate: HeartRateDiagnostics?,
    /** How the band behaved (v10): counts only, no measured value. Null when the activity has no file of a band. */
    val band: BandDiagnostics? = null,
)

/**
 * The band's side of a recording, so that a tester's report shows whether the link and the electrodes held. Counts of
 * the feature frames, and the band's own counters from its last status record (null when none arrived).
 */
@Serializable
data class BandDiagnostics(
    val frames: Int,
    /** Frames of an unknown version or cut short: received, never read. */
    val unreadFrames: Int,
    val problemFrames: Map<SynapseProblem, Int>,
    val statusRecords: Int,
    val firmwareBuild: Long?,
    val ringOverflow: Long?,
    val refusedNotifications: Long?,
    val readErrors: Long?,
)

@Serializable
data class AlgorithmVersions(
    val distance: String,
    val time: String,
    val speed: String,
    val quality: String,
    /** The heart-rate algorithm version (`hr-v2`) when heart-rate samples were recorded, null otherwise. */
    val heartRate: String? = null,
)

/**
 * Why the recorder did not use an input it was handed (F5: counted, never silent).
 *
 * `@Serializable` on purpose: the store keeps a `Map<DroppedInputReason, Int>` and looks its serializer up at the top of
 * `ActivityStore.kt`. Without the annotation Kotlin/Native could not resolve it, the initializer of that file threw,
 * and no `ActivityStore` could be built on iOS (found by running the store tests on the simulator).
 */
@Serializable
enum class DroppedInputReason {
    /** A fix arrived while no activity existed (e.g. a service restarted before recovery). */
    NO_ACTIVE_ACTIVITY,

    /** A late fix arrived after the activity had ended. */
    ACTIVITY_ENDED,

    /** The platform produced a fix the sample model rejects (NaN, out-of-range coordinate). */
    INVALID_SAMPLE,

    /** The strap sent a value the heart-rate model rejects (a bpm above 300, an RR of 0 ms). */
    INVALID_HEART_RATE,

    /** The sample was valid but the device could not write it (disk full, I/O error): it is lost, and counted. */
    STORAGE_WRITE_FAILED,

    /** A frame of a Synapse band arrived after its sidecar had reached the size the server accepts (ADR-0030). */
    BAND_FILE_FULL,
}

/**
 * What one interruption cost. All times are wall clock (display only): [lastSampleBeforeMs] is the last
 * stored fix before the recovery, [firstSampleAfterMs] the first one after it. A tester compares
 * [lastSampleBeforeMs] with the instant they killed the app to check the "<= 1 sample interval" claim.
 */
@Serializable
data class RecoveryGap(
    val lastSampleBeforeMs: Long?,
    val recoveredAtMs: Long,
    val firstSampleAfterMs: Long?,
    val gapMs: Long?,
    /** The monotonic clock was found restarted (reboot) and the offset changed. */
    val rebootDetected: Boolean,
)

@Serializable
data class TimelineEvent(
    /** Effective (continuous) monotonic millis; see `StateEvent.clockOffsetMs`. */
    val elapsedRealtimeMs: Long,
    val timeMs: Long,
    val state: ActivityState,
    val reason: Reason,
)

/**
 * Collects [RecoveryGap]s while an activity is replayed or recorded. One class used by both `replay()` and
 * `ActivityRecorder`, so the live report and a rebuilt one cannot disagree.
 */
internal class RecoveryGapTracker {
    private val gaps = mutableListOf<RecoveryGap>()
    private var lastSampleTimeMs: Long? = null
    private var awaitingFirstSample = false

    fun onSample(timeMs: Long) {
        if (awaitingFirstSample) {
            val open = gaps.last()
            val before = open.lastSampleBeforeMs
            gaps[gaps.lastIndex] =
                open.copy(firstSampleAfterMs = timeMs, gapMs = if (before == null) null else timeMs - before)
            awaitingFirstSample = false
        }
        lastSampleTimeMs = timeMs
    }

    fun onRecovered(
        recoveredAtMs: Long,
        rebootDetected: Boolean,
    ) {
        gaps += RecoveryGap(lastSampleTimeMs, recoveredAtMs, null, null, rebootDetected)
        awaitingFirstSample = true
    }

    fun snapshot(): List<RecoveryGap> = gaps.toList()
}

/** Static context a tester adds alongside [DiagnosticsReport] when filing a device-matrix row. No device IDs. */
@Serializable
data class DeviceInfo(
    /** Hardware model: Build.MODEL on Android, the `utsname` machine identifier (e.g. iPhone15,2) on iOS. */
    val model: String,
    val osVersion: String,
    val appVersion: String,
    // Everything below is nullable and has no Kotlin default on purpose: Swift cannot see default arguments,
    // so a native caller states each value (or nil) explicitly and a new field cannot be forgotten.
    val manufacturer: String?,
    /** The commit the build came from (ADR-0019), so a matrix row and a store crash report can be matched. */
    val buildId: String?,
    /** `{PRECISE,APPROXIMATE}_{ALWAYS,WHILE_IN_USE}`, `DENIED` or (iOS) `NOT_DETERMINED`: one vocabulary on both phones, never free text. */
    val locationPermission: String?,
    val powerSaverOn: Boolean?,
    /** Android only: the app is exempt from battery optimisation. */
    val batteryOptimisationExempt: Boolean?,
)

/**
 * The one place a [DiagnosticsReport] is assembled, so the report a recorder builds live and the one rebuilt
 * from a stored file (`ActivityStore.diagnosticsOf`, the history screen) cannot drift apart.
 */
internal fun diagnosticsReport(
    activityId: String,
    sport: Sport,
    startedAtMs: Long,
    totalSamples: Int,
    recordingSamples: Int,
    recordLosses: Map<RecordLossReason, Int>,
    recoveries: Int,
    metrics: ActivitySnapshot,
    quality: QualityReport,
    batteryStartPercent: Int?,
    batteryEndPercent: Int?,
    batteryReadingCount: Int,
    droppedInputs: Map<DroppedInputReason, Int>,
    recoveryGaps: List<RecoveryGap>,
    events: List<TimelineEvent>,
    endedAtMs: Long?,
    locationGaps: SignalGaps,
    heartRateDiagnostics: HeartRateDiagnostics?,
    heartRate: String? = null,
    band: BandDiagnostics? = null,
): DiagnosticsReport {
    val hours = metrics.elapsedMs / 3_600_000.0
    val drainPerHour =
        if (batteryReadingCount < 2 || hours <= 0.0 || batteryStartPercent == null || batteryEndPercent == null) {
            null
        } else {
            (batteryStartPercent - batteryEndPercent) / hours
        }
    return DiagnosticsReport(
        formatVersion = DIAGNOSTICS_FORMAT_VERSION,
        activityId = activityId,
        sport = sport,
        startedAtMs = startedAtMs,
        totalSamples = totalSamples,
        recordingSamples = recordingSamples,
        recordLosses = recordLosses,
        recoveries = recoveries,
        distanceM = metrics.distanceM,
        elapsedMs = metrics.elapsedMs,
        movingMs = metrics.movingMs,
        pausedMs = metrics.pausedMs,
        quality = quality,
        batteryStartPercent = batteryStartPercent,
        batteryEndPercent = batteryEndPercent,
        batteryDrainPercentPerHour = drainPerHour,
        algorithms =
            AlgorithmVersions(
                distance = DISTANCE_ALGORITHM_VERSION,
                time = TIME_ALGORITHM_VERSION,
                speed = SPEED_ALGORITHM_VERSION,
                quality = QUALITY_ALGORITHM_VERSION,
                heartRate = heartRate,
            ),
        stationaryMs = metrics.stationaryMs,
        endedAtMs = endedAtMs,
        droppedInputs = droppedInputs,
        recoveryGaps = recoveryGaps,
        events = events,
        locationGaps = locationGaps,
        heartRate = heartRateDiagnostics,
        band = band,
    )
}

private val diagnosticsJsonFormat = Json { prettyPrint = true }

/**
 * Pretty JSON for export/sharing — what the Android/iOS "export diagnostics" actions write out. An
 * extension function (like [exportGpxToFile]) so it's a plain member call from Swift, not a `DiagnosticsKt`
 * file-facade call.
 */
fun DiagnosticsReport.toJson(device: DeviceInfo): String = toJson(device, null)

/**
 * The same export with the reasons the app's process ended ([ProcessExit], Android 11+; null elsewhere). Only the
 * exits since this activity started are kept ([processExitsSince]), so a row of the device matrix names what killed
 * the recording (S5, S6, S11) with no store crash report behind it (ADR-0019).
 */
fun DiagnosticsReport.toJson(
    device: DeviceInfo,
    processExits: List<ProcessExit>?,
    gpxCheck: GpxCheck? = null,
    distances: DistanceReport? = null,
): String =
    diagnosticsJsonFormat.encodeToString(
        DiagnosticsExport.serializer(),
        DiagnosticsExport(
            this,
            device,
            processExits?.let { processExitsSince(it, startedAtMs) },
            gpxCheck,
            distances,
        ),
    )

@Serializable
private data class DiagnosticsExport(
    val report: DiagnosticsReport,
    val device: DeviceInfo,
    val processExits: List<ProcessExit>? = null,
    val gpxCheck: GpxCheck? = null,
    val distances: DistanceReport? = null,
)

/**
 * The candidates for `distance-v2` over one activity, in metres, and how good the signal was: totals only, never a
 * coordinate. With the length of a measured course they say which candidate is right (S59).
 */
@Serializable
data class DistanceReport(
    val cleanM: Double,
    val gatedM: Double,
    val speedM: Double,
    val mixedM: Double,
    /** Null when no fix had an accuracy. */
    val medianAccuracyM: Double?,
    /** The share of the fixes that carried a speed: with few of them `speedM` is mostly `cleanM`. */
    val speedPercent: Double,
)

/** Reads the whole file: for an export, off the main thread. Null when it cannot be read. */
fun ActivityStore.distanceReportOf(activityId: String): DistanceReport? {
    metadataOf(activityId) ?: return null
    val candidates = DistanceCandidates()
    val accuracies = mutableListOf<Double>()
    var fixes = 0
    var withSpeed = 0
    replay(
        this,
        activityId,
        onMeteredSample = { sample ->
            candidates.onSample(sample)
            sample.horizontalAccuracyM?.let(accuracies::add)
            fixes++
            if (sample.speedMps != null) withSpeed++
        },
        onRecordingEnd = { candidates.onBreak() },
    )
    return DistanceReport(
        cleanM = candidates.cleanM,
        gatedM = candidates.gatedM,
        speedM = candidates.speedM,
        mixedM = candidates.mixedM,
        medianAccuracyM = accuracies.sorted().getOrNull(accuracies.size / 2),
        speedPercent = if (fixes == 0) 0.0 else 100.0 * withSpeed / fixes,
    )
}

/**
 * What the app found when it read back the GPX it exports: counts only, never a coordinate. It is not the validation
 * against the GPX schema, which needs the schema and is a test of the build (`GpxExportTest`).
 */
@Serializable
data class GpxCheck(
    /** An XML parser read the file to its end. */
    val wellFormed: Boolean,
    val segments: Int,
    val points: Int,
    /** Points with no usable latitude, longitude or time. */
    val badPoints: Int,
) {
    /** The file is whole and holds every one of the [recordingSamples] of the report. */
    fun isGood(recordingSamples: Int): Boolean = wellFormed && badPoints == 0 && points == recordingSamples
}

/**
 * One end of the app's process, as the platform recorded it. [reason] is a fixed name (`CRASH`, `ANR`, `SIGNALED`...),
 * never the platform's free-text description or a stack trace: those can hold paths and user content.
 */
@Serializable
data class ProcessExit(
    val atMs: Long,
    val reason: String,
    /** The process importance at the time (Android `IMPORTANCE_*`), when the platform gave one. */
    val importance: Int?,
)

/** The latest [limit] exits at or after [sinceMs], oldest first. */
fun processExitsSince(
    exits: List<ProcessExit>,
    sinceMs: Long,
    limit: Int = MAX_PROCESS_EXITS,
): List<ProcessExit> = exits.filter { it.atMs >= sinceMs }.sortedBy { it.atMs }.takeLast(limit)

private const val MAX_PROCESS_EXITS = 20
