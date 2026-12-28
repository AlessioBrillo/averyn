package dev.averyn.tracking

import dev.averyn.domain.ActivityState
import dev.averyn.domain.LocationSample
import dev.averyn.domain.Reason
import dev.averyn.domain.Sport
import dev.averyn.domain.StateEvent
import dev.averyn.sensors.HR_ALGORITHM_VERSION
import dev.averyn.sensors.HeartRateSample
import kotlinx.io.IOException
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ActivityRecorderTest {
    private lateinit var dir: Path
    private lateinit var store: ActivityStore

    @BeforeTest
    fun setUp() {
        dir = createTestDir("averyn-recorder-test")
        store = ActivityStore(dir)
    }

    @AfterTest
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun sample(
        elapsedMs: Long,
        lat: Double,
    ) = LocationSample(elapsedMs, elapsedMs, lat, 0.0, 5.0)

    // ADR-0044: no position ever arrives, so the sensor is what moves the clock of the activity.
    private fun indoor(
        recorder: ActivityRecorder,
        untilMs: Long = 60_000,
    ) {
        recorder.start("in", Sport.INDOOR, 10_000, 1_000_000)
        for (t in 1_000L..untilMs step 1_000L) {
            recorder.onHeartRate(HeartRateSample(1_000_000 + t, 10_000 + t, 60))
        }
    }

    @Test
    fun anIndoorActivityRecordsAtOnceAndItsTimeComesFromTheSensor() {
        val recorder = ActivityRecorder(store)
        indoor(recorder)
        assertEquals(ActivityState.RECORDING, recorder.currentState)
        assertEquals(60_000, recorder.snapshot().metrics.elapsedMs)

        recorder.pause(70_000, 1_060_000)
        recorder.onHeartRate(HeartRateSample(1_070_000, 80_000, 60)) // stored, not counted
        recorder.resume(90_000, 1_080_000)
        val live = recorder.stop(100_000, 1_090_000)

        assertEquals(90_000, live.metrics.elapsedMs)
        assertEquals(20_000, live.metrics.pausedMs)
        assertEquals(70_000, live.metrics.movingMs)
        assertEquals(0.0, live.metrics.distanceM)
        assertEquals(null, live.metrics.paceSecPerKm)
        assertEquals(QualityGrade.UNKNOWN, live.quality.grade)
        assertEquals(live.metrics, replay(store, "in").metrics.snapshot(), "the server must get the same numbers")
    }

    @Test
    fun anIndoorActivityKilledIsRecoveredUpToItsLastHeartRate() {
        indoor(ActivityRecorder(store), untilMs = 600_000)

        val recovered = ActivityRecorder(store)
        recovered.recover("in", nowElapsedRealtimeMs = 640_000, nowTimeMs = 1_630_000)

        assertEquals(ActivityState.RECORDING, recovered.currentState)
        assertEquals(600_000, recovered.snapshot().metrics.elapsedMs)
        assertEquals(1_600_000, recovered.lastKnownTimeMs)
        val done = recovered.stop(recovered.lastKnownElapsedRealtimeMs, recovered.lastKnownTimeMs)
        assertEquals(600_000, done.metrics.elapsedMs)
        assertEquals(
            1_600_000,
            done.diagnostics.recoveryGaps
                .single()
                .lastSampleBeforeMs,
        )
    }

    @Test
    fun theTimeSinceTheStartIgnoresTheWallClockAndGoesOnAfterAKillAndAReboot() {
        val recorder = ActivityRecorder(store)
        assertEquals(null, recorder.sinceStartMs(0))
        recorder.start("a1", Sport.RUN, 10_000, 1_000_000)
        recorder.gpsReady(12_000, 9_000_000) // the wall clock was corrected by hours
        assertEquals(5_000, recorder.sinceStartMs(15_000))

        val killed = ActivityRecorder(store)
        killed.recover("a1", 20_000, 9_008_000)
        assertEquals(11_000, killed.sinceStartMs(21_000))

        val rebooted = ActivityRecorder(store)
        rebooted.recover("a1", 500, 9_030_000) // the clock restarted; the wall clock says 22 s after the last event
        assertEquals(33_000, rebooted.sinceStartMs(1_500))
    }

    @Test
    fun aFailedRecoveryLeavesTheRecorderIdleAndCountsLateFixesAsDropped() {
        val recorder = ActivityRecorder(store)

        assertFailsWith<Exception> { recorder.recover("missing", 1_000, 1_000) }

        assertEquals(ActivityState.IDLE, recorder.currentState)
        assertEquals(null, recorder.currentActivityId)
        recorder.onSample(sample(1_100, 0.0)) // a fix that arrives meanwhile is not appended to a ghost
        assertEquals(emptyList(), store.interrupted())
    }

    @Test
    fun aStartTheDiskRefusesLeavesTheRecorderIdleAndUsable() {
        val recorder = ActivityRecorder(store)
        SystemFileSystem.createDirectories(Path(dir, "a1.jsonl")) // a directory in the way: the file cannot be written

        assertFailsWith<IOException> { recorder.start("a1", Sport.RUN, 0, 0) }

        assertEquals(ActivityState.IDLE, recorder.currentState)
        assertEquals(null, recorder.currentActivityId)
        recorder.start("a2", Sport.RUN, 10, 10)
        assertEquals(ActivityState.PREPARING, recorder.currentState)
    }

    @Test
    fun theStateIsTakenOnlyAfterTheRecoveredEventIsStored() {
        val first = ActivityRecorder(store)
        first.start("a1", Sport.RUN, 0, 0)
        first.gpsReady(10, 10)
        first.onSample(sample(20, 0.0))

        val recovered = ActivityRecorder(store)
        recovered.recover("a1", 1_000, 1_000)

        assertEquals(ActivityState.RECORDING, recovered.currentState)
        assertEquals(ActivityState.RECORDING, store.interrupted().single().let { store.lastStateOf(it.activityId) })
    }

    @Test
    fun interruptFailsBeforeTheFirstFixPausesWhileRecordingAndIgnoresTheRest() {
        val recorder = ActivityRecorder(store)
        assertEquals(null, recorder.interrupt(0, 0, Reason.PROVIDER_DISABLED))
        recorder.start("a1", Sport.RUN, 0, 0)
        assertEquals(ActivityState.FAILED, recorder.interrupt(10, 10, Reason.PROVIDER_DISABLED))
        assertEquals(null, recorder.interrupt(20, 20, Reason.PROVIDER_DISABLED))

        recorder.start("a2", Sport.RUN, 100, 100)
        recorder.gpsReady(110, 110)
        assertEquals(ActivityState.PAUSED, recorder.interrupt(120, 120, Reason.PROVIDER_DISABLED))
        assertEquals(null, recorder.interrupt(130, 130, Reason.PROVIDER_DISABLED))
    }

    @Test
    fun happyPathStartRecordPauseResumeStop() {
        val recorder = ActivityRecorder(store)
        recorder.start("a1", Sport.RUN, 0, 0)
        assertEquals(ActivityState.PREPARING, recorder.currentState)
        recorder.gpsReady(100, 100)
        assertEquals(ActivityState.RECORDING, recorder.currentState)

        val step = 100.0 / 111_195.08
        recorder.onSample(sample(100, 0.0))
        recorder.onSample(sample(10_100, step))

        recorder.pause(10_100, 10_100)
        assertEquals(ActivityState.PAUSED, recorder.currentState)
        recorder.resume(70_100, 70_100)
        assertEquals(ActivityState.RECORDING, recorder.currentState)

        recorder.onSample(sample(70_100, step))
        recorder.onSample(sample(80_100, 2 * step))

        val completed = recorder.stop(80_100, 80_100)
        assertEquals(ActivityState.COMPLETED, recorder.currentState)
        assertEquals(200.0, completed.metrics.distanceM, 1.0)
        assertEquals(60_000L, completed.metrics.pausedMs)
    }

    @Test
    fun illegalTransitionThrows() {
        val recorder = ActivityRecorder(store)
        assertFailsWith<IllegalStateException> { recorder.pause(0, 0) } // IDLE -> PAUSED is not legal
    }

    @Test
    fun onSampleDuringPausedIsStoredButNotUsedForMetrics() {
        val recorder = ActivityRecorder(store)
        recorder.start("a1", Sport.RUN, 0, 0)
        recorder.gpsReady(0, 0)
        recorder.onSample(sample(0, 0.0))
        recorder.pause(1_000, 1_000)
        recorder.onSample(sample(2_000, 1.0)) // arrives while PAUSED: stored, not metered

        var sampleCount = 0
        store.forEachRecord("a1") { record -> if (record is ActivityRecord.Sample) sampleCount++ }
        assertEquals(2, sampleCount) // both raw samples are durable (F5): nothing silently lost
    }

    @Test
    fun failMovesToFailedAndKeepsData() {
        val recorder = ActivityRecorder(store)
        recorder.start("a1", Sport.RUN, 0, 0)
        recorder.gpsReady(0, 0)
        recorder.onSample(sample(0, 0.0))
        recorder.fail(1_000, 1_000, Reason.PERMISSION_REVOKED)
        assertEquals(ActivityState.FAILED, recorder.currentState)

        var sampleCount = 0
        store.forEachRecord("a1") { record -> if (record is ActivityRecord.Sample) sampleCount++ }
        assertEquals(1, sampleCount) // FAILED never means data discarded (TDD-0001 §5.2)
    }

    @Test
    fun recoverResumesAnInterruptedRecordingActivity() {
        val original = ActivityRecorder(store)
        original.start("a1", Sport.RUN, 0, 0)
        original.gpsReady(0, 0)
        val step = 100.0 / 111_195.08
        original.onSample(sample(0, 0.0))
        original.onSample(sample(10_000, step))
        // No stop() call: simulates a kill while RECORDING.

        assertEquals(listOf("a1"), store.interrupted().map { it.activityId })

        val fresh = ActivityRecorder(store)
        val result = fresh.recover("a1", 20_000, 20_000)
        assertTrue(result is RecoveryResult.Resumed)
        assertEquals(100.0, result.snapshot.metrics.distanceM, 1.0)
        assertEquals(ActivityState.RECORDING, fresh.currentState)

        // The recorder is live again: further samples and a normal stop work as usual.
        fresh.onSample(sample(20_000, 2 * step))
        val completed = fresh.stop(30_000, 30_000)
        assertEquals(200.0, completed.metrics.distanceM, 1.0)
    }

    @Test
    fun theDroppedInputCountsSurviveAKill() {
        val original = ActivityRecorder(store)
        original.start("a1", Sport.RUN, 0, 0)
        original.gpsReady(0, 0)
        original.recordDroppedInput(DroppedInputReason.INVALID_HEART_RATE)
        original.recordDroppedInput(DroppedInputReason.INVALID_SAMPLE)
        // No stop(): a kill. The counters were written when each reason first appeared.

        // What a history export of that activity says, from a process that never saw the recorder:
        assertEquals(
            mapOf(DroppedInputReason.INVALID_HEART_RATE to 1, DroppedInputReason.INVALID_SAMPLE to 1),
            store.diagnosticsOf("a1")?.droppedInputs,
        )

        // A fix that arrived before the recovery (no activity yet) is added to the ones from before the kill.
        val fresh = ActivityRecorder(store)
        fresh.recordDroppedInput(DroppedInputReason.INVALID_SAMPLE)
        fresh.recover("a1", 10_000, 10_000)
        val diagnostics = fresh.stop(20_000, 20_000).diagnostics
        assertEquals(2, diagnostics.droppedInputs[DroppedInputReason.INVALID_SAMPLE])
        assertEquals(1, diagnostics.droppedInputs[DroppedInputReason.INVALID_HEART_RATE])
    }

    @Test
    fun theDroppedInputCountsGoWithTheActivity() {
        val recorder = ActivityRecorder(store)
        recorder.start("a1", Sport.RUN, 0, 0)
        recorder.recordDroppedInput(DroppedInputReason.INVALID_SAMPLE)
        assertEquals(1, store.readDroppedInputs("a1").size)

        store.delete("a1")

        assertEquals(emptyMap(), store.readDroppedInputs("a1"))
    }

    @Test
    fun aRecoveredActivityKeepsItsHeartRateAndANewOneStartsWithout() {
        val original = ActivityRecorder(store)
        original.start("a1", Sport.RUN, 0, 0)
        original.gpsReady(0, 0)
        original.onSample(sample(0, 0.0))
        original.onHeartRate(HeartRateSample(1_000, 1_000, 140))

        val fresh = ActivityRecorder(store)
        fresh.recover("a1", 5_000, 5_000)
        val recovered = fresh.stop(6_000, 6_000).diagnostics
        assertEquals(HR_ALGORITHM_VERSION, recovered.algorithms.heartRate)

        // The same recorder serves the next activity: it has no heart rate, and must not be stamped with one.
        fresh.start("a2", Sport.RUN, 10_000, 10_000)
        fresh.gpsReady(10_000, 10_000)
        fresh.onSample(sample(10_000, 0.0))
        assertEquals(
            null,
            fresh
                .stop(11_000, 11_000)
                .diagnostics.algorithms.heartRate,
        )
    }

    /** One sample every 10 s, 50 m apart: a kilometre in 200 s. */
    private fun ActivityRecorder.run(
        from: Int,
        to: Int,
        bpm: Int?,
    ) = (from..to).forEach { i ->
        bpm?.let { onHeartRate(HeartRateSample(i * 10_000L, i * 10_000L, it)) }
        onSample(sample(i * 10_000L, i * 50.0 / 111_195.08))
    }

    @Test
    fun theSplitsCarryTheirHeartRateAndSurviveAKill() {
        val spoken = mutableListOf<SplitCue>()
        val first = ActivityRecorder(store).apply { onSplit = { spoken += it } }
        first.start("a1", Sport.RUN, 0, 0)
        first.gpsReady(0, 0)
        first.run(0, 30, bpm = 140) // 1.5 km

        assertEquals(1, first.snapshot().lastSplit?.index)
        assertEquals(140, first.snapshot().lastSplit?.avgHrBpm)
        assertEquals(140, first.snapshot().heartRate?.bpm)

        val recovered = ActivityRecorder(store).apply { onSplit = { spoken += it } }
        recovered.recover("a1", 301_000, 301_000)
        assertEquals(first.snapshot().lastSplit, recovered.snapshot().lastSplit)
        assertEquals(listOf(1), spoken.map { it.index }) // the recovery says nothing again

        recovered.run(31, 41, bpm = null)
        val second = recovered.snapshot().lastSplit!!
        assertEquals(listOf(1, 2), spoken.map { it.index })
        assertEquals(200_000.0, second.splitMovingMs.toDouble(), 2_000.0) // the whole kilometre, over the kill
        assertEquals(140, second.avgHrBpm) // from the samples before the kill, which the file still has

        recovered.stop(420_000, 420_000)
        recovered.start("a2", Sport.RUN, 500_000, 500_000)
        assertEquals(null, recovered.snapshot().lastSplit)
        assertEquals(null, recovered.snapshot().heartRate)
    }

    @Test
    fun recoverFinalizesAnActivityKilledWhileStopping() {
        val original = ActivityRecorder(store)
        original.start("a1", Sport.RUN, 0, 0)
        original.gpsReady(0, 0)
        original.onSample(sample(0, 0.0))
        original.onSample(sample(10_000, 100.0 / 111_195.08))
        // Manually append a STOPPING event without COMPLETED, simulating a kill mid-finalize.
        store.appendEvent("a1", StateEvent(10_000, 10_000, ActivityState.STOPPING, Reason.USER))

        val fresh = ActivityRecorder(store)
        val result = fresh.recover("a1", 20_000, 20_000)
        assertTrue(result is RecoveryResult.Completed)
        assertEquals(100.0, result.activity.metrics.distanceM, 1.0)
    }
}
