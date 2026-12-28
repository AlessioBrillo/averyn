package dev.averyn.tracking

import dev.averyn.domain.ActivityState
import dev.averyn.domain.LocationSample
import dev.averyn.domain.Reason
import dev.averyn.domain.Sport
import dev.averyn.domain.StateEvent
import dev.averyn.sensors.HeartRateSample
import dev.averyn.sensors.RrInterval
import dev.averyn.sensors.SYNAPSE_FEATURE_FRAME_BYTES
import dev.averyn.sensors.encodeSynapseSidecarRecord
import dev.averyn.sensors.readSynapseSidecar
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.writeString
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ActivityStoreTest {
    private lateinit var dir: Path
    private lateinit var store: ActivityStore

    @BeforeTest
    fun setUp() {
        dir = createTestDir("averyn-activity-store-test")
        store = ActivityStore(dir)
    }

    @AfterTest
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun sample(elapsedMs: Long) = LocationSample(elapsedMs, elapsedMs, 45.0, 9.0, 5.0)

    @Test
    fun onlyAFailedActivityWithoutSamplesIsAnEmptyFailure() {
        store.create(ActivityMetadata("empty", Sport.RUN, 0))
        store.appendEvent("empty", StateEvent(0, 0, ActivityState.PREPARING, Reason.USER))
        store.appendEvent("empty", StateEvent(1, 1, ActivityState.FAILED, Reason.ERROR))
        store.create(ActivityMetadata("partial", Sport.RUN, 0))
        store.appendEvent("partial", StateEvent(0, 0, ActivityState.RECORDING, Reason.GPS_READY))
        store.appendSample("partial", sample(10))
        store.appendEvent("partial", StateEvent(20, 20, ActivityState.FAILED, Reason.ERROR))
        store.create(ActivityMetadata("preparing", Sport.RUN, 0))
        store.appendEvent("preparing", StateEvent(0, 0, ActivityState.PREPARING, Reason.USER))

        assertEquals(true, store.isEmptyFailure("empty"))
        assertEquals(false, store.isEmptyFailure("partial"))
        assertEquals(false, store.isEmptyFailure("preparing"))
        assertEquals(false, store.isEmptyFailure("missing"))
    }

    @Test
    fun lastStateOfReadsOnlyTheEventLinesAndIgnoresDamagedOnes() {
        store.create(ActivityMetadata("a1", Sport.RUN, 0))
        store.appendEvent("a1", StateEvent(0, 0, ActivityState.PREPARING, Reason.USER))
        store.appendEvent("a1", StateEvent(1, 1, ActivityState.RECORDING, Reason.GPS_READY))
        repeat(50) { store.appendSample("a1", sample(100L + it)) }
        store.appendEvent("a1", StateEvent(200, 200, ActivityState.PAUSED, Reason.USER))
        repeat(5) { store.appendSample("a1", sample(300L + it)) }
        val path = Path(dir, "a1.jsonl")
        SystemFileSystem.sink(path, append = true).buffered().use { it.writeString("EVENT {\"elapsedRe") }

        assertEquals(ActivityState.PAUSED, store.lastStateOf("a1"))
        assertEquals(null, store.lastStateOf("missing"))
    }

    @Test
    fun roundTripsSamplesAndEventsInOrder() {
        store.create(ActivityMetadata("a1", Sport.RUN, 1_000))
        store.appendEvent("a1", StateEvent(0, 1_000, ActivityState.PREPARING, Reason.USER))
        store.appendSample("a1", sample(100))
        store.appendSample("a1", sample(200))
        store.appendEvent("a1", StateEvent(200, 1_200, ActivityState.RECORDING, Reason.GPS_READY))

        val records = mutableListOf<ActivityRecord>()
        store.forEachRecord("a1") { records += it }

        assertEquals(4, records.size)
        assertEquals(sample(100), (records[1] as ActivityRecord.Sample).sample)
        assertEquals(ActivityState.RECORDING, (records[3] as ActivityRecord.Event).event.state)
    }

    @Test
    fun metadataOfReadsWithoutScanningRecords() {
        store.create(ActivityMetadata("a1", Sport.RIDE, 5_000))
        store.appendSample("a1", sample(0))
        assertEquals(ActivityMetadata("a1", Sport.RIDE, 5_000), store.metadataOf("a1"))
    }

    @Test
    fun truncatedTrailingLineIsCountedNotSilentlyDropped() {
        store.create(ActivityMetadata("a1", Sport.RUN, 0))
        store.appendSample("a1", sample(0))
        // Simulate a kill mid-write: append a syntactically incomplete SAMPLE line with no trailing newline.
        val path = Path(dir, "a1.jsonl")
        SystemFileSystem.sink(path, append = true).buffered().use { it.writeString("SAMPLE {\"timeMs\":1,\"elapsedRe") }

        val records = mutableListOf<ActivityRecord>()
        val losses = mutableListOf<RecordLossReason>()
        store.forEachRecord("a1", onLoss = { losses += it }) { records += it }

        assertEquals(1, records.size) // the good sample is still read back
        assertEquals(listOf(RecordLossReason.TRUNCATED_RECORD), losses)
    }

    @Test
    fun aCompleteLineThatBreaksTheModelIsAnInvalidValueNotATruncatedLine() {
        store.create(ActivityMetadata("a1", Sport.RUN, 0))
        store.appendSample("a1", sample(0))
        val path = Path(dir, "a1.jsonl")
        SystemFileSystem.sink(path, append = true).buffered().use {
            // Complete JSON, newline included: a latitude of 123 and a heart rate of 500 are not places or beats.
            it.writeString(
                "SAMPLE {\"timeMs\":2,\"elapsedRealtimeMs\":2,\"latitude\":123.0,\"longitude\":0.0," +
                    "\"horizontalAccuracyM\":5.0}\n",
            )
            it.writeString("HR {\"timeMs\":3,\"elapsedRealtimeMs\":3,\"bpm\":500}\n")
        }

        val records = mutableListOf<ActivityRecord>()
        val losses = mutableListOf<RecordLossReason>()
        store.forEachRecord("a1", onLoss = { losses += it }) { records += it }

        // Whatever the serialization library throws for a value that breaks the model, the answer is the same:
        // counted, with its own reason, and the good records around it are still read.
        assertEquals(1, records.size)
        assertEquals(listOf(RecordLossReason.INVALID_VALUE, RecordLossReason.INVALID_VALUE), losses)
    }

    @Test
    fun interruptedFindsActivitiesLeftRecordingOrPausedOrStopping() {
        store.create(ActivityMetadata("recording", Sport.RUN, 0))
        store.appendEvent("recording", StateEvent(0, 0, ActivityState.RECORDING, Reason.GPS_READY))

        store.create(ActivityMetadata("completed", Sport.RUN, 0))
        store.appendEvent("completed", StateEvent(0, 0, ActivityState.RECORDING, Reason.GPS_READY))
        store.appendEvent("completed", StateEvent(1, 1, ActivityState.STOPPING, Reason.USER))
        store.appendEvent("completed", StateEvent(1, 1, ActivityState.COMPLETED, Reason.USER))

        val interruptedIds = store.interrupted().map { it.activityId }.toSet()
        assertEquals(setOf("recording"), interruptedIds)
    }

    @Test
    fun eventWithoutBatteryPercentDecodesFromAnOlderStoreFormat() {
        store.create(ActivityMetadata("a1", Sport.RUN, 0))
        // No "batteryPercent" key: what a pre-diagnostics-v1 app wrote. ignoreUnknownKeys handles new fields
        // added later; the default value here must handle an *older* file missing a newer field.
        val path = Path(dir, "a1.jsonl")
        SystemFileSystem.sink(path, append = true).buffered().use {
            it.writeString(
                "EVENT {\"elapsedRealtimeMs\":0,\"timeMs\":0,\"state\":\"RECORDING\",\"reason\":\"GPS_READY\"}\n",
            )
        }

        val records = mutableListOf<ActivityRecord>()
        store.forEachRecord("a1") { records += it }

        assertEquals(null, (records.single() as ActivityRecord.Event).event.batteryPercent)
    }

    @Test
    fun listReturnsEveryStoredActivity() {
        store.create(ActivityMetadata("a1", Sport.WALK, 0))
        store.create(ActivityMetadata("a2", Sport.HIKE, 0))
        assertEquals(setOf("a1", "a2"), store.list().map { it.activityId }.toSet())
    }

    @Test
    fun deleteRemovesTheFile() {
        store.create(ActivityMetadata("a1", Sport.RUN, 0))
        store.delete("a1")
        assertTrue(store.list().isEmpty())
    }

    @Test
    fun metadataDefaultsToFormatVersion1AndRoundTripsWith2() {
        // Old-style metadata without formatVersion decodes to 1.
        store.create(ActivityMetadata("a1", Sport.RUN, 0))
        assertEquals(1, store.metadataOf("a1")!!.formatVersion)

        // New-style metadata is written and read back with formatVersion 2.
        store.create(ActivityMetadata("a2", Sport.RIDE, 1_000, formatVersion = 2))
        assertEquals(2, store.metadataOf("a2")!!.formatVersion)
    }

    @Test
    fun heartRateRecordsRoundTripThroughForEachRecord() {
        store.create(ActivityMetadata("a1", Sport.RUN, 0, formatVersion = 2))
        store.appendHeartRate("a1", HeartRateSample(1000, 1000, 137, true))
        store.appendHeartRate("a1", HeartRateSample(2000, 2000, 142, false))

        val hrSamples = mutableListOf<HeartRateSample>()
        val losses = mutableListOf<RecordLossReason>()
        store.forEachRecord("a1", onLoss = { losses += it }) { record ->
            if (record is ActivityRecord.HeartRate) hrSamples += record.sample
        }

        assertEquals(listOf(HeartRateSample(1000, 1000, 137, true), HeartRateSample(2000, 2000, 142, false)), hrSamples)
        assertTrue(losses.isEmpty())
    }

    @Test
    fun unknownRecordKindIsCountedAsLossNotACrash() {
        store.create(ActivityMetadata("a1", Sport.RUN, 0))
        val path = Path(dir, "a1.jsonl")
        SystemFileSystem.sink(path, append = true).buffered().use {
            it.writeString("HR {\"bogus\":true}\n") // not a valid HeartRateSample JSON
        }

        val losses = mutableListOf<RecordLossReason>()
        store.forEachRecord("a1", onLoss = { losses += it }) { }

        assertEquals(listOf(RecordLossReason.TRUNCATED_RECORD), losses)
    }

    @Test
    fun rrSidecarRoundTrip() {
        store.createRrMetadata(ActivityMetadata("a1", Sport.RUN, 0))
        store.appendRrInterval("a1", RrInterval(1000, 1000, 857))
        store.appendRrInterval("a1", RrInterval(2000, 2000, 800))

        val rrs = mutableListOf<RrInterval>()
        val losses = mutableListOf<RecordLossReason>()
        store.forEachRrRecord("a1", onLoss = { losses += it }) { rrs += it }

        assertEquals(listOf(RrInterval(1000, 1000, 857), RrInterval(2000, 2000, 800)), rrs)
        assertTrue(losses.isEmpty())
        assertEquals(ActivityMetadata("a1", Sport.RUN, 0, formatVersion = RR_FORMAT_VERSION), store.rrMetadataOf("a1"))
    }

    @Test
    fun anOutOfRangeRrValueIsNotACutLine() {
        store.createRrMetadata(ActivityMetadata("a1", Sport.RUN, 0))
        store.appendRrInterval("a1", RrInterval(1000, 1000, 857))
        // Complete JSON that breaks the model, then a line cut in the middle, then a good one.
        val path = Path(dir, "a1.rr.jsonl")
        path.appendText("RR {\"timeMs\":2000,\"elapsedRealtimeMs\":2000,\"rrMs\":0}\n")
        path.appendText("RR {\"timeMs\":3000,\"elapsedRealtim")
        path.appendText("\nRR {\"timeMs\":4000,\"elapsedRealtimeMs\":4000,\"rrMs\":900}\n")

        val rrs = mutableListOf<RrInterval>()
        val losses = mutableListOf<RecordLossReason>()
        store.forEachRrRecord("a1", onLoss = { losses += it }) { rrs += it }

        assertEquals(listOf(857, 900), rrs.map { it.rrMs })
        assertEquals(listOf(RecordLossReason.INVALID_VALUE, RecordLossReason.TRUNCATED_RECORD), losses)
    }

    @Test
    fun anActivityKilledBeforeItsFirstFixIsDiscardedAndOneWithDataIsNot() {
        // Killed while PREPARING, nothing recorded.
        store.create(ActivityMetadata("empty", Sport.RUN, 0, formatVersion = 2))
        store.appendEvent("empty", StateEvent(0, 0, ActivityState.PREPARING, Reason.USER))
        // Killed while PREPARING, but a fix had been stored.
        store.create(ActivityMetadata("data", Sport.RUN, 0, formatVersion = 2))
        store.appendEvent("data", StateEvent(0, 0, ActivityState.PREPARING, Reason.USER))
        store.appendSample("data", LocationSample(10, 10, 0.0, 0.0, 5.0))
        // The one this process is recording right now.
        store.create(ActivityMetadata("live", Sport.RUN, 0, formatVersion = 2))
        store.appendEvent("live", StateEvent(0, 0, ActivityState.PREPARING, Reason.USER))
        // A recording that was interrupted: the recovery's business, not this.
        store.create(ActivityMetadata("rec", Sport.RUN, 0, formatVersion = 2))
        store.appendEvent("rec", StateEvent(0, 0, ActivityState.RECORDING, Reason.GPS_READY))

        assertEquals(1, store.discardEmptyPreparing(exceptId = "live"))

        assertEquals(setOf("data", "live", "rec"), store.list().map { it.activityId }.toSet())
    }

    @Test
    fun aPreparingFileStartedJustNowIsNotDiscardedUnderTheRecorder() {
        store.create(ActivityMetadata("fresh", Sport.RUN, 1_000_000, formatVersion = 2))
        store.appendEvent("fresh", StateEvent(0, 1_000_000, ActivityState.PREPARING, Reason.USER))
        store.create(ActivityMetadata("old", Sport.RUN, 0, formatVersion = 2))
        store.appendEvent("old", StateEvent(0, 0, ActivityState.PREPARING, Reason.USER))

        val removed = store.discardEmptyPreparing(exceptId = null, nowTimeMs = 1_000_000 + 60_000)

        assertEquals(1, removed)
        assertEquals(setOf("fresh"), store.list().map { it.activityId }.toSet())
    }

    @Test
    fun anOrphanedPreparingFileWithDataIsClosedAsFailedAndKept() {
        store.create(ActivityMetadata("data", Sport.RUN, 0, formatVersion = 2))
        store.appendEvent("data", StateEvent(0, 0, ActivityState.PREPARING, Reason.USER))
        store.appendSample("data", LocationSample(10, 10, 0.0, 0.0, 5.0))
        store.create(ActivityMetadata("fresh", Sport.RUN, 9_000_000, formatVersion = 2))
        store.appendEvent("fresh", StateEvent(0, 9_000_000, ActivityState.PREPARING, Reason.USER))
        store.appendSample("fresh", LocationSample(10, 9_000_010, 0.0, 0.0, 5.0))

        assertEquals(1, store.failOrphanedPreparing(exceptId = null, nowTimeMs = 9_000_000 + 60_000))

        assertEquals(ActivityState.FAILED, store.lastStateOf("data"))
        assertEquals(ActivityState.PREPARING, store.lastStateOf("fresh"))
        assertEquals(setOf("data", "fresh"), store.list().map { it.activityId }.toSet())
    }

    @Test
    fun rrSidecarHeaderIsTheActivityItBelongsTo() {
        val metadata = ActivityMetadata("a1", Sport.RIDE, 12_345, formatVersion = 2)
        store.createRrMetadata(metadata)

        // The sidecar has its own format version, but it says which activity it was recorded with.
        assertEquals(
            ActivityMetadata("a1", Sport.RIDE, 12_345, formatVersion = RR_FORMAT_VERSION),
            store.rrMetadataOf("a1"),
        )
    }

    @Test
    fun ensureRrMetadataWritesTheHeaderOnlyOnce() {
        val metadata = ActivityMetadata("a1", Sport.RUN, 0)

        assertTrue(store.ensureRrMetadata(metadata))
        assertFalse(store.ensureRrMetadata(metadata))

        store.appendRrInterval("a1", RrInterval(1000, 1000, 857))
        val rrs = mutableListOf<RrInterval>()
        store.forEachRrRecord("a1") { rrs += it }

        assertEquals(listOf(RrInterval(1000, 1000, 857)), rrs)
        assertEquals(ActivityMetadata("a1", Sport.RUN, 0, formatVersion = RR_FORMAT_VERSION), store.rrMetadataOf("a1"))
    }

    @Test
    fun theSidecarIsNotAnActivityOfItsOwn() {
        store.create(ActivityMetadata("a1", Sport.RUN, 0))
        store.createRrMetadata(ActivityMetadata("a1", Sport.RUN, 0))
        store.appendRrInterval("a1", RrInterval(1000, 1000, 857))

        // The sidecar is a file of the activity, not another activity: the list holds it once.
        assertEquals(listOf("a1"), store.list().map { it.activityId })
    }

    @Test
    fun rrSidecarIsDeletedIndependently() {
        store.createRrMetadata(ActivityMetadata("a1", Sport.RUN, 0))
        store.appendRrInterval("a1", RrInterval(1000, 1000, 857))
        store.deleteRr("a1")

        assertEquals(null, store.rrMetadataOf("a1"))
        // The main activity file is untouched.
        store.create(ActivityMetadata("a1", Sport.RUN, 0))
        assertEquals(1, store.metadataOf("a1")!!.formatVersion)
    }

    @Test
    fun aBandFrameThatDoesNotFitOrCannotBeWrittenIsCountedAndNeverThrows() {
        val dropped = mutableListOf<DroppedInputReason>()
        val features = SynapseSidecarKind.FEATURES
        val sink = store.synapseSink("a1", features) { dropped += it }
        assertTrue(store.appendSynapse("a1", features, ByteArray(features.maxBytes.toInt() - 1)))

        sink.append(byteArrayOf(1)) // the last byte that fits
        sink.append(byteArrayOf(2))
        assertEquals(listOf(DroppedInputReason.BAND_FILE_FULL), dropped)

        // A directory in the way: nothing can be written.
        SystemFileSystem.createDirectories(Path(dir, "a2.synapse.bin"))
        store.synapseSink("a2", features) { dropped += it }.append(byteArrayOf(1))
        assertEquals(listOf(DroppedInputReason.BAND_FILE_FULL, DroppedInputReason.STORAGE_WRITE_FAILED), dropped)
    }

    /** A version-2 feature frame with every byte set, so that a masked field shows. */
    private fun bandRecord() =
        encodeSynapseSidecarRecord(1_000, ByteArray(SYNAPSE_FEATURE_FRAME_BYTES) { 1 }.also { it[0] = 2 })

    @Test
    fun aWithdrawnConsentDeletesItsFilesAndMasksItsFieldsOfTheLiveActivityLater() {
        for (id in listOf("done", "live")) {
            store.create(ActivityMetadata(id, Sport.RUN, 0))
            for (kind in SynapseSidecarKind.entries) store.appendSynapse(id, kind, bandRecord())
        }

        assertFalse(store.eraseWithdrawn(setOf("raw_signals"), liveId = "live"))
        assertFalse(store.hasSynapse("done", SynapseSidecarKind.RAW))
        assertFalse(store.hasSynapse("live", SynapseSidecarKind.RAW))

        fun rmssdOf(id: String) =
            readSynapseSidecar(store.readSynapse(id, SynapseSidecarKind.FEATURES))
                .records
                .single()
                .frame
                .copyOfRange(20, 24)
        val measured = ByteArray(4) { 1 }
        val notAvailable = ByteArray(4) { -1 }
        assertTrue(store.eraseWithdrawn(setOf("hrv_analysis"), liveId = "live"), "the band is still writing it")
        assertContentEquals(notAvailable, rmssdOf("done"))
        assertContentEquals(measured, rmssdOf("live"))
        store.maskSynapse("live", setOf("hrv_analysis"))
        assertContentEquals(notAvailable, rmssdOf("live"))

        store.eraseWithdrawn(setOf("signal_quality"), liveId = null)
        assertFalse(store.hasSynapse("done", SynapseSidecarKind.FEATURES))
        assertEquals(setOf("done", "live"), store.activityIds().toSet(), "the activities stay")
    }

    @Test
    fun aSynapseSidecarIsAppendedReadAndDeletedPerKind() {
        assertFalse(store.hasSynapse("a1", SynapseSidecarKind.FEATURES))
        assertTrue(store.appendSynapse("a1", SynapseSidecarKind.FEATURES, byteArrayOf(1, 2)))
        assertTrue(store.appendSynapse("a1", SynapseSidecarKind.FEATURES, byteArrayOf(3)))
        assertTrue(store.appendSynapse("a1", SynapseSidecarKind.RAW, byteArrayOf(9)))
        assertContentEquals(byteArrayOf(1, 2, 3), store.readSynapse("a1", SynapseSidecarKind.FEATURES))
        store.deleteSynapse("a1", SynapseSidecarKind.FEATURES)
        assertFalse(store.hasSynapse("a1", SynapseSidecarKind.FEATURES))
        assertTrue(store.hasSynapse("a1", SynapseSidecarKind.RAW), "the other kind is untouched")
        store.deleteSynapse("a1", SynapseSidecarKind.FEATURES) // absent: no-op
    }

    @Test
    fun aSynapseSidecarStopsAtItsCapAndWritesNothingPastIt() {
        val almost = ByteArray((SynapseSidecarKind.FEATURES.maxBytes - 4).toInt())
        assertTrue(store.appendSynapse("a1", SynapseSidecarKind.FEATURES, almost))
        assertFalse(store.appendSynapse("a1", SynapseSidecarKind.FEATURES, ByteArray(5)))
        assertEquals(almost.size, store.readSynapse("a1", SynapseSidecarKind.FEATURES).size)
        assertTrue(store.appendSynapse("a1", SynapseSidecarKind.FEATURES, ByteArray(4)), "exactly the cap still fits")
    }

    @Test
    fun theSynapseSidecarsAreNotActivitiesAndDoNotListAsOne() {
        store.create(ActivityMetadata("a1", Sport.RUN, 0))
        store.appendSynapse("a1", SynapseSidecarKind.FEATURES, byteArrayOf(1))
        store.appendSynapse("a1", SynapseSidecarKind.RAW, byteArrayOf(1))
        assertEquals(listOf("a1"), store.list().map { it.activityId })
    }

    @Test
    fun theSinkAppendsToTheActivitysSidecar() {
        store.synapseSink("a1", SynapseSidecarKind.RAW).append(byteArrayOf(7, 8))
        assertContentEquals(byteArrayOf(7, 8), store.readSynapse("a1", SynapseSidecarKind.RAW))
    }
}
