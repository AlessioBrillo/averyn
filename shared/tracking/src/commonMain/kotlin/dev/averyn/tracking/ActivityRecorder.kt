package dev.averyn.tracking

import dev.averyn.domain.ActivityState
import dev.averyn.domain.LocationSample
import dev.averyn.domain.Reason
import dev.averyn.domain.Sport
import dev.averyn.domain.StateEvent
import dev.averyn.metrics.ActivityMetrics
import dev.averyn.metrics.ActivitySnapshot
import dev.averyn.sensors.HR_ALGORITHM_VERSION
import dev.averyn.sensors.HeartRateMetrics
import dev.averyn.sensors.HeartRateSample
import kotlinx.io.IOException
import kotlin.math.abs

/**
 * A recovery decides the monotonic clock was restarted (reboot) when "now" is behind the last known activity
 * time, or when the raw clock and the wall clock disagree about how long the interruption was by more than
 * this. Sized above NTP corrections and below any realistic reboot (TDD-0006 section 5.2).
 */
private const val CLOCK_DISAGREEMENT_TOLERANCE_MS = 60_000L
private const val DROPPED_INPUT_WRITE_EVERY = 10

data class LiveSnapshot(
    val state: ActivityState,
    val metrics: ActivitySnapshot,
    val quality: QualityReport,
    /** The last heart rate received, whatever its age: the reader decides when it is too old to show. */
    val heartRate: HeartRateSample? = null,
    /** The last whole kilometre (or mile) of the activity; null before the first. */
    val lastSplit: SplitCue? = null,
)

data class CompletedActivity(
    val activityId: String,
    val sport: Sport,
    val metrics: ActivitySnapshot,
    val quality: QualityReport,
    val diagnostics: DiagnosticsReport,
)

/**
 * What [ActivityRecorder.recover] found for one interrupted activity (TDD-0001 F4).
 *
 * A `sealed class`, not a `sealed interface`: Kotlin/Native's Objective-C/Swift export turns a sealed
 * interface into a Swift `protocol`, whose nested implementations aren't reachable as `Foo.Bar` from Swift
 * (a `sealed class` exports as a real base class with genuinely nested subclasses instead).
 */
sealed class RecoveryResult {
    /** Was RECORDING or PAUSED: the recorder is live again, ready for the user to resume/pause/stop it. */
    data class Resumed(
        val activityId: String,
        val sport: Sport,
        val snapshot: LiveSnapshot,
        /** Corrupt/truncated lines skipped during replay (F5: counted, never silently dropped). */
        val droppedRecordCount: Int,
    ) : RecoveryResult()

    /** Was STOPPING (killed mid-finalize): finalizing is a pure computation, so it's just re-run now. */
    data class Completed(
        val activity: CompletedActivity,
        /** Corrupt/truncated lines skipped during replay (F5: counted, never silently dropped). */
        val droppedRecordCount: Int,
    ) : RecoveryResult()
}

/**
 * Owns the [ActivityState] machine (TDD-0001 §5.2) and the durable record of one activity at a time,
 * combining [ActivityStore] (durability, F3), [QualityAssessor]/[QualityReportAccumulator] and
 * [ActivityMetrics] (live numbers). Every method takes the caller's own `elapsedRealtimeMs`/`timeMs` —
 * the recorder never reads a clock itself, so it stays pure Kotlin and deterministic for tests (TDD-0001 §4).
 */
class ActivityRecorder(
    private val store: ActivityStore,
) {
    var listener: ((LiveSnapshot) -> Unit)? = null

    /** Native adapter hook: returns the device's current battery percent (0–100), or null if unknown. */
    var batteryPercent: (() -> Int?)? = null

    /** Native adapter hook: where and with what the activity is recorded, read at [start]. */
    var origin: (() -> RecordingOrigin)? = null

    /** The length of a split (1000 m or 1609.344 m, from the profile). Read by [start] and [recover]. */
    var splitUnitM: Double = 1_000.0

    /** Every split as it ends, live only: a recovery does not repeat the ones already passed. */
    var onSplit: ((SplitCue) -> Unit)? = null

    private var state: ActivityState = ActivityState.IDLE
    private var activityId: String? = null

    /** The id of the activity this recorder currently serves, null when IDLE. Readable from the UI thread. */
    val currentActivityId: String? get() = activityId

    /**
     * The metadata of the activity this recorder currently serves, or null when IDLE. The heart-rate sidecar
     * carries the same activity id, sport and start time as the activity it belongs to (ADR-0020).
     */
    fun currentMetadata(): ActivityMetadata? {
        val id = activityId ?: return null
        val currentSport = sport ?: return null
        return ActivityMetadata(id, currentSport, startedAtMs, formatVersion = CURRENT_FORMAT_VERSION)
    }

    private var sport: Sport? = null
    private var startedAtMs: Long = 0
    private var qualityAssessor = QualityAssessor()
    private var qualityAccumulator = QualityReportAccumulator()
    private var metrics = ActivityMetrics()

    // Diagnostics counters (F8/diagnostics-v1): reset per activity in start()/recover() so a reused recorder
    // doesn't carry a previous activity's numbers into the next one's report.
    private var totalSamples = 0
    private var recordingSamples = 0
    private val recordLosses = mutableMapOf<RecordLossReason, Int>()

    // Inputs this recorder could not use (F5). Deliberately not reset by recover(): a service that was restarted
    // before it could recover has already dropped fixes, and they belong to the activity it then recovers.
    private val droppedInputs = mutableMapOf<DroppedInputReason, Int>()
    private var recoveries = 0

    // Continuous monotonic clock (TDD-0006 section 5.2): raw platform values plus this offset. 0 until a reboot.
    private var clockOffsetMs = 0L
    private var recoveryGaps = RecoveryGapTracker()
    private val timeline = mutableListOf<TimelineEvent>()
    private var batteryStartPercent: Int? = null
    private var batteryEndPercent: Int? = null
    private var batteryReadingCount = 0

    /** True once at least one HR sample has been stored for this activity (diagnostics stamps the heart-rate algorithm version). */
    private var hrRecorded = false

    /**
     * The heart-rate metric of the activity (`hr-v2`), fed with the samples of the recording state only.
     *
     * It is the same accumulator the analysis uses (docs/metrics/heart-rate.md), so the numbers of the local
     * summary and the ones of the server cannot drift apart.
     */
    private var heartRateMetrics = HeartRateMetrics()

    private var lastHeartRate: HeartRateSample? = null
    private var splits = LiveSplits(splitUnitM)

    // The gaps of the two signals inside the recording intervals (diagnostics-v5); see [SignalGapTracker].
    private var locationGaps = SignalGapTracker()
    private var heartRateGaps = SignalGapTracker()

    private fun resetDiagnosticsCounters() {
        locationGaps = SignalGapTracker()
        heartRateGaps = SignalGapTracker()
        totalSamples = 0
        recordingSamples = 0
        recordLosses.clear()
        recoveries = 0
        batteryStartPercent = null
        batteryEndPercent = null
        batteryReadingCount = 0
    }

    private fun trackBattery(percent: Int?) {
        if (percent == null) return
        if (batteryStartPercent == null) batteryStartPercent = percent
        batteryEndPercent = percent
        batteryReadingCount++
    }

    val currentState: ActivityState get() = state

    /**
     * The elapsed/wall-clock time of the last thing that actually happened to this activity — a sample, a
     * pause/resume, or (after [recover]) the last pre-crash record. Unlike "now", this never jumps forward
     * across an app-relaunch gap: use it (not the caller's own clock) to finalize a recovered activity that
     * the user chooses to finish without resuming live tracking.
     */
    val lastKnownElapsedRealtimeMs: Long get() = lastKnownEffectiveMs - clockOffsetMs
    var lastKnownTimeMs: Long = 0
        private set

    // Same instant as above on the continuous clock; `lastKnownElapsedRealtimeMs` is expressed in the clock the
    // native caller reads (raw), so that `stop(lastKnownElapsedRealtimeMs, ...)` lands exactly on it.
    private var lastKnownEffectiveMs = 0L

    /** Records "the last thing that happened", from a raw platform timestamp. */
    private fun trackLastKnown(
        elapsedRealtimeMs: Long,
        timeMs: Long,
    ) {
        lastKnownEffectiveMs = elapsedRealtimeMs + clockOffsetMs
        lastKnownTimeMs = timeMs
    }

    /** Raw platform timestamp -> continuous clock, the clock every metric works on. */
    private fun effective(elapsedRealtimeMs: Long) = elapsedRealtimeMs + clockOffsetMs

    /**
     * How long after the start of the activity the platform's [elapsedRealtimeMs] is, on the continuous clock: a
     * correction of the wall clock does not move it, and it goes on after a kill and after a reboot. Null when IDLE.
     */
    fun sinceStartMs(elapsedRealtimeMs: Long): Long? =
        timeline
            .firstOrNull()
            ?.takeIf { activityId != null }
            ?.let { effective(elapsedRealtimeMs) - it.elapsedRealtimeMs }

    /** Counts an input the caller could not turn into a usable fix (e.g. NaN coordinates) - F5. */
    fun recordDroppedInput(reason: DroppedInputReason) {
        val count = (droppedInputs[reason] ?: 0) + 1
        droppedInputs[reason] = count
        // Kept on disk too, so a kill does not lose the count. A new reason is written at once, a repeated one
        // every tenth time (a strap sending garbage at 1 Hz must not cost a write a second): a kill loses at
        // most nine counts of the same reason.
        if (count == 1 || count % DROPPED_INPUT_WRITE_EVERY == 0) persistDroppedInputs()
    }

    private fun persistDroppedInputs() {
        activityId?.let { store.writeDroppedInputs(it, droppedInputs) }
    }

    /** Current numbers, callable anytime (not just from [listener]) — e.g. right after [start] or [recover]. */
    fun snapshot(): LiveSnapshot =
        LiveSnapshot(state, metrics.snapshot(), qualityAccumulator.build(), lastHeartRate, splits.last)

    @Throws(IOException::class)
    fun start(
        activityId: String,
        sport: Sport,
        elapsedRealtimeMs: Long,
        timeMs: Long,
    ) {
        // One recorder serves many activities (the apps keep one for the process lifetime): a finished one
        // starts over, and each activity gets its own quality/metrics accumulators.
        if (state.isTerminal) state = ActivityState.IDLE
        val next = state.transitionTo(ActivityState.PREPARING)
        clockOffsetMs = 0
        recoveryGaps = RecoveryGapTracker()
        timeline.clear()
        droppedInputs.clear()
        hrRecorded = false
        this.activityId = activityId
        this.sport = sport
        this.startedAtMs = timeMs
        qualityAssessor = QualityAssessor()
        qualityAccumulator = QualityReportAccumulator()
        metrics = ActivityMetrics()
        heartRateMetrics = HeartRateMetrics()
        lastHeartRate = null
        splits = LiveSplits(splitUnitM)
        resetDiagnosticsCounters()
        trackLastKnown(elapsedRealtimeMs, timeMs)
        // New files are always format version 2 (ADR-0020): the reader accepts `HR ` records, whether or not
        // this particular activity ends up having any. Version 1 is only for files written before that.
        try {
            val from = origin?.invoke()
            store.create(
                ActivityMetadata(
                    activityId,
                    sport,
                    timeMs,
                    formatVersion = CURRENT_FORMAT_VERSION,
                    timeZone = from?.timeZone,
                    deviceModel = from?.deviceModel,
                    osVersion = from?.osVersion,
                    appVersion = from?.appVersion,
                    buildId = from?.buildId,
                    altitudeDatum = from?.altitudeDatum,
                    sensorMaker = from?.sensorMaker,
                    sensorModel = from?.sensorModel,
                    sensorFirmware = from?.sensorFirmware,
                ),
            )
            logEvent(elapsedRealtimeMs, timeMs, ActivityState.PREPARING, Reason.USER)
        } catch (e: IOException) {
            // The disk refused the file: no activity exists, and a fix arriving now must not be appended to one.
            this.activityId = null
            throw e
        }
        state = next
        if (!sport.usesLocation) begin(elapsedRealtimeMs, timeMs, Reason.USER) else emit()
    }

    /** PREPARING -> RECORDING. Event first, state after, as pause() does: a full disk leaves it PREPARING. */
    private fun begin(
        elapsedRealtimeMs: Long,
        timeMs: Long,
        reason: Reason,
    ) {
        val next = state.transitionTo(ActivityState.RECORDING)
        logEvent(elapsedRealtimeMs, timeMs, ActivityState.RECORDING, reason)
        state = next
        if (sport?.usesLocation == false) metrics.onTime(effective(elapsedRealtimeMs))
        trackLastKnown(elapsedRealtimeMs, timeMs)
        emit()
    }

    /**
     * The user gave up while waiting for the first fix (PREPARING -> IDLE, TDD-0001 §5.2): nothing was recorded,
     * so nothing is kept and the activity file is removed.
     */
    @Throws(IOException::class)
    fun cancel() {
        state = state.transitionTo(ActivityState.IDLE)
        activityId?.let { store.delete(it) }
        activityId = null
        emit()
    }

    /** The native adapter calls this on the first fix after [start], or [fail] if none arrives. */
    @Throws(IOException::class)
    fun gpsReady(
        elapsedRealtimeMs: Long,
        timeMs: Long,
    ) = begin(elapsedRealtimeMs, timeMs, Reason.GPS_READY)

    /**
     * Every raw sample, in every non-terminal state (PREPARING/RECORDING/PAUSED/STOPPING) — stored durably
     * before use (F3), never dropped (F5). The native adapter should call this unconditionally for every
     * fix it receives; gating the call itself on `currentState == RECORDING` would silently lose samples
     * that arrive while PAUSED instead of just excluding them from live metrics, which is what this does.
     */
    fun onSample(sample: LocationSample) {
        val id = activityId
        if (id == null) {
            recordDroppedInput(DroppedInputReason.NO_ACTIVE_ACTIVITY)
            return
        }
        if (state.isTerminal) {
            // a stray late callback after stop()/fail(): nothing to append to anymore, but it is counted
            recordDroppedInput(DroppedInputReason.ACTIVITY_ENDED)
            return
        }
        try {
            store.appendSample(id, sample) // raw, exactly as the platform reported it
        } catch (e: IOException) {
            // Disk full or an I/O error: the fix is lost, and counted, instead of ending the recording thread.
            recordDroppedInput(DroppedInputReason.STORAGE_WRITE_FAILED)
            return
        }
        totalSamples++
        recoveryGaps.onSample(sample.timeMs)
        trackLastKnown(sample.elapsedRealtimeMs, sample.timeMs)
        var ended = emptyList<SplitCue>()
        if (state == ActivityState.RECORDING) {
            recordingSamples++
            locationGaps.onSample(effective(sample.elapsedRealtimeMs), sample.timeMs)
            if (ingestSample(sample.onClock(clockOffsetMs), qualityAssessor, qualityAccumulator, metrics)) {
                ended = splits.onSnapshot(metrics.snapshot())
            }
        }
        emit()
        ended.forEach { onSplit?.invoke(it) }
    }

    /** A heart-rate sample from the sensor adapter: stored durably (F3), excluded from GPS metrics. */
    fun onHeartRate(sample: HeartRateSample) {
        val id = activityId
        if (id == null) {
            recordDroppedInput(DroppedInputReason.NO_ACTIVE_ACTIVITY)
            return
        }
        if (state.isTerminal) {
            recordDroppedInput(DroppedInputReason.ACTIVITY_ENDED)
            return
        }
        try {
            store.appendHeartRate(id, sample)
        } catch (e: IOException) {
            recordDroppedInput(DroppedInputReason.STORAGE_WRITE_FAILED)
            return
        }
        // The metric counts the samples of the recording state only: the ones of a paused activity are stored
        // but are not part of `hr-v2` (docs/metrics/heart-rate.md).
        if (state == ActivityState.RECORDING) {
            heartRateMetrics.onSample(sample.bpm)
            splits.onHeartRate(sample.bpm)
            heartRateGaps.onSample(effective(sample.elapsedRealtimeMs), sample.timeMs)
            if (sport?.usesLocation == false) metrics.onTime(effective(sample.elapsedRealtimeMs))
        }
        if (sport?.usesLocation == false) {
            // Nothing else says how far an indoor activity got: a recovery and its report start from here.
            recoveryGaps.onSample(sample.timeMs)
            trackLastKnown(sample.elapsedRealtimeMs, sample.timeMs)
        }
        hrRecorded = true
        lastHeartRate = sample
        emit()
    }

    /**
     * The location source is gone while an activity exists (F9). Before the first fix there is nothing to keep, so
     * the activity fails; once recording it is paused with the reason and the data stays resumable. Never throws for
     * a state with nothing to interrupt (IDLE, PAUSED, STOPPING, terminal): returns the new state, or null then.
     */
    @Throws(IOException::class)
    fun interrupt(
        elapsedRealtimeMs: Long,
        timeMs: Long,
        reason: Reason,
    ): ActivityState? =
        when (state) {
            ActivityState.PREPARING -> fail(elapsedRealtimeMs, timeMs, reason)
            ActivityState.RECORDING -> pause(elapsedRealtimeMs, timeMs, reason)
            else -> null
        }?.let { state }

    @Throws(IOException::class)
    fun pause(
        elapsedRealtimeMs: Long,
        timeMs: Long,
        reason: Reason = Reason.USER,
    ) {
        // The event is written before the state changes: a full disk throws here and leaves the recorder as it was
        // (the caller can retry) instead of in a state the file does not know.
        val next = state.transitionTo(ActivityState.PAUSED)
        logEvent(elapsedRealtimeMs, timeMs, ActivityState.PAUSED, reason)
        state = next
        metrics.onPause(effective(elapsedRealtimeMs))
        trackLastKnown(elapsedRealtimeMs, timeMs)
        emit()
    }

    @Throws(IOException::class)
    fun resume(
        elapsedRealtimeMs: Long,
        timeMs: Long,
    ) {
        val next = state.transitionTo(ActivityState.RECORDING)
        logEvent(elapsedRealtimeMs, timeMs, ActivityState.RECORDING, Reason.USER)
        state = next
        metrics.onResume(effective(elapsedRealtimeMs))
        trackLastKnown(elapsedRealtimeMs, timeMs)
        emit()
    }

    /** Finalization (STOPPING → COMPLETED) is synchronous in MVP-0: no upload/processing step to wait for. */
    @Throws(IOException::class)
    fun stop(
        elapsedRealtimeMs: Long,
        timeMs: Long,
    ): CompletedActivity {
        // STOPPING already: an earlier stop() wrote that event and then could not write COMPLETED (a full disk). The
        // retry only closes the activity; the first half is not repeated.
        if (state != ActivityState.STOPPING) {
            val stopping = state.transitionTo(ActivityState.STOPPING)
            logEvent(elapsedRealtimeMs, timeMs, ActivityState.STOPPING, Reason.USER)
            state = stopping
            metrics.finish(effective(elapsedRealtimeMs))
            trackLastKnown(elapsedRealtimeMs, timeMs)
            // The counts of a reason repeated fewer than ten times since the last write are still only in memory:
            // the history reads them from the file, so they go there before the activity is closed.
            if (droppedInputs.isNotEmpty()) persistDroppedInputs()
        }
        val completed = state.transitionTo(ActivityState.COMPLETED)
        logEvent(elapsedRealtimeMs, timeMs, ActivityState.COMPLETED, Reason.USER)
        state = completed
        val result = buildCompletedActivity()
        emit()
        return result
    }

    @Throws(IOException::class)
    fun fail(
        elapsedRealtimeMs: Long,
        timeMs: Long,
        reason: Reason,
    ) {
        val next = state.transitionTo(ActivityState.FAILED)
        logEvent(elapsedRealtimeMs, timeMs, ActivityState.FAILED, reason)
        state = next
        trackLastKnown(elapsedRealtimeMs, timeMs)
        emit()
        // ponytail: no DiagnosticsReport for a FAILED activity (there's no CompletedActivity to attach it to)
        // even though all its counters exist here. A fail-time report is only needed once the history/detail
        // view (post-MVP-0) wants to show diagnostics for a failed run; add a buildDiagnostics() call here then.
    }

    private fun logEvent(
        elapsedRealtimeMs: Long,
        timeMs: Long,
        newState: ActivityState,
        reason: Reason,
    ) {
        val id = activityId ?: return
        val battery = batteryPercent?.invoke()
        if (newState != ActivityState.RECORDING || reason == Reason.RECOVERED) {
            locationGaps.breakStream()
            heartRateGaps.breakStream()
        }
        trackBattery(battery)
        // Stored raw; the offset travels on RECOVERED events only, which is what replay() reads it from.
        val offset = if (reason == Reason.RECOVERED) clockOffsetMs else 0L
        store.appendEvent(id, StateEvent(elapsedRealtimeMs, timeMs, newState, reason, battery, offset))
        timeline += TimelineEvent(effective(elapsedRealtimeMs), timeMs, newState, reason)
    }

    private fun emit() {
        listener?.invoke(snapshot())
    }

    private fun buildCompletedActivity(): CompletedActivity {
        val metricsSnapshot = metrics.snapshot()
        val quality = qualityAccumulator.build()
        val diagnostics = buildDiagnostics(metricsSnapshot, quality)
        // The local summary (TDD-0011): the numbers of an activity that is not on the server yet. It is a
        // cache of derived data, so a failure to write it must not fail the activity.
        val recordingMs = (metricsSnapshot.elapsedMs - metricsSnapshot.pausedMs).coerceAtLeast(0L)
        val summary =
            buildLocalSummary(
                activityId = activityId!!,
                sport = sport!!.name,
                startedAtMs = startedAtMs,
                metrics = metricsSnapshot,
                quality = quality,
                diagnostics = diagnostics,
                heartRate = if (hrRecorded) heartRateMetrics.snapshot(recordingMs) else null,
                endedAtMs = lastKnownTimeMs,
            )
        store.writeLocalSummary(summary)
        return CompletedActivity(activityId!!, sport!!, metricsSnapshot, quality, diagnostics)
    }

    private fun buildDiagnostics(
        metrics: ActivitySnapshot,
        quality: QualityReport,
    ): DiagnosticsReport =
        diagnosticsReport(
            activityId = activityId!!,
            sport = sport!!,
            startedAtMs = startedAtMs,
            totalSamples = totalSamples,
            recordingSamples = recordingSamples,
            recordLosses = recordLosses.toMap(),
            recoveries = recoveries,
            metrics = metrics,
            quality = quality,
            batteryStartPercent = batteryStartPercent,
            batteryEndPercent = batteryEndPercent,
            batteryReadingCount = batteryReadingCount,
            droppedInputs = droppedInputs.toMap(),
            recoveryGaps = recoveryGaps.snapshot(),
            events = timeline.toList(),
            endedAtMs = lastKnownTimeMs,
            locationGaps = locationGaps.snapshot(),
            heartRateDiagnostics =
                if (hrRecorded) {
                    heartRateDiagnostics(
                        heartRateMetrics.snapshot((metrics.elapsedMs - metrics.pausedMs).coerceAtLeast(0L)),
                        heartRateGaps.snapshot(),
                    )
                } else {
                    null
                },
            heartRate = if (hrRecorded) HR_ALGORITHM_VERSION else null,
        )

    /**
     * Rebuilds this recorder from a stored activity (F4) with [replay] (streaming, bounded memory), after a
     * kill/crash/reboot, and logs a RECOVERED event at [nowElapsedRealtimeMs]. Call on a fresh
     * [ActivityRecorder]; [store]`.interrupted()` finds which activity ids need this.
     */
    @Throws(IOException::class)
    fun recover(
        activityId: String,
        nowElapsedRealtimeMs: Long,
        nowTimeMs: Long,
    ): RecoveryResult =
        try {
            recoverUnchecked(activityId, nowElapsedRealtimeMs, nowTimeMs)
        } catch (e: Exception) {
            // A full disk or an unreadable file: this recorder serves no activity, so a fix arriving now is counted
            // as dropped instead of being appended to a half-rebuilt one. The files stay on disk for the next launch.
            this.activityId = null
            state = ActivityState.IDLE
            throw e
        }

    private fun recoverUnchecked(
        activityId: String,
        nowElapsedRealtimeMs: Long,
        nowTimeMs: Long,
    ): RecoveryResult {
        val replayed = replay(store, activityId, splitUnitM = splitUnitM)
        store.sealTruncatedTail(activityId) // after the replay, which counts the cut line; before any append
        val metadata = replayed.metadata
        this.activityId = activityId
        this.sport = metadata.sport
        this.startedAtMs = metadata.startedAtMs
        metrics = replayed.metrics
        qualityAssessor = replayed.assessor
        qualityAccumulator = replayed.quality
        // The heart-rate metric of the activity so far: the samples of the recording state are already in it.
        heartRateMetrics = replayed.heartRate
        hrRecorded = replayed.hasHeartRate
        lastHeartRate = null
        splits = checkNotNull(replayed.splits)
        // What was dropped before the kill is on disk; what was dropped since (before this recovery) is in memory.
        for ((reason, count) in store.readDroppedInputs(activityId)) {
            droppedInputs[reason] = (droppedInputs[reason] ?: 0) + count
        }
        persistDroppedInputs()
        resetDiagnosticsCounters()
        totalSamples = replayed.totalSamples
        recordingSamples = replayed.recordingSamples
        recordLosses.putAll(replayed.recordLosses)
        recoveries = replayed.recoveries
        batteryStartPercent = replayed.batteryStartPercent
        batteryEndPercent = replayed.batteryEndPercent
        batteryReadingCount = replayed.batteryReadingCount
        recoveryGaps = replayed.recoveryGaps
        locationGaps = replayed.locationGaps
        heartRateGaps = replayed.heartRateGaps
        timeline.clear()
        timeline.addAll(replayed.timeline)

        // Is "now" on the same monotonic clock the file was written on? (TDD-0006 section 5.2.) If the raw clock
        // is behind the last known activity time it was restarted by a reboot; if it merely disagrees with the
        // wall clock about the length of the interruption by more than a minute, the same goes (the new boot can
        // already be older than the old one). Either way "now" is placed at last-known + wall-clock gap.
        val previousOffsetMs = replayed.clockOffsetMs
        val lastKnownEffective = replayed.lastKnownElapsedRealtimeMs
        val wallGapMs = maxOf(0L, nowTimeMs - replayed.lastKnownTimeMs)
        val expectedNowMs = lastKnownEffective + wallGapMs
        val candidateNowMs = nowElapsedRealtimeMs + previousOffsetMs
        val rebooted =
            candidateNowMs < lastKnownEffective ||
                abs(candidateNowMs - expectedNowMs) > CLOCK_DISAGREEMENT_TOLERANCE_MS
        clockOffsetMs = if (rebooted) expectedNowMs - nowElapsedRealtimeMs else previousOffsetMs
        lastKnownEffectiveMs = lastKnownEffective
        lastKnownTimeMs = replayed.lastKnownTimeMs

        val lastState = replayed.lastState
        val droppedRecordCount = replayed.recordLosses.values.sum()
        recoveries++ // this recovery itself; past ones were counted from the replayed RECOVERED events
        recoveryGaps.onRecovered(nowTimeMs, rebootDetected = clockOffsetMs != previousOffsetMs)
        logEvent(nowElapsedRealtimeMs, nowTimeMs, lastState, Reason.RECOVERED)
        // The recorder takes the state only once the RECOVERED event is on disk: a thread feeding fixes meanwhile
        // sees IDLE, not a half-recovered RECORDING.
        state = lastState

        return if (lastState == ActivityState.STOPPING) {
            state = state.transitionTo(ActivityState.COMPLETED)
            // Finalize at the last known activity time, not "now" (relaunch can happen long after the kill):
            // the event carries that time, so replay() closes the activity at the same instant.
            val finishedAtRawMs = lastKnownEffectiveMs - clockOffsetMs
            logEvent(finishedAtRawMs, lastKnownTimeMs, ActivityState.COMPLETED, Reason.RECOVERED)
            metrics.finish(lastKnownEffectiveMs)
            RecoveryResult.Completed(
                buildCompletedActivity(),
                droppedRecordCount,
            )
        } else {
            RecoveryResult.Resumed(
                activityId,
                metadata.sport,
                snapshot(),
                droppedRecordCount,
            )
        }
    }
}
