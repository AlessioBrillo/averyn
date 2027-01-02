package dev.averyn.tracking

import dev.averyn.domain.LocationSample
import dev.averyn.domain.Sport
import dev.averyn.sensors.RrInterval
import dev.averyn.sensors.encodeSynapseSidecarRecord
import dev.averyn.sensors.readSynapseSidecar
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val SYNAPSE_FEATURE_BYTES = 27

class ImportAllTest {
    private val oldDir = createTestDir("import-old")
    private val export = createTestDir("import-export")
    private val newDir = createTestDir("import-new")
    private val old = ActivityStore(oldDir)
    private val new = ActivityStore(newDir)
    private val all = setOf("rr_recording", "hrv_analysis", "signal_quality", "raw_signals")

    @AfterTest
    fun tearDown() = listOf(oldDir, export, newDir).forEach { it.deleteRecursively() }

    private fun recorded(id: String) {
        val recorder = ActivityRecorder(old)
        recorder.start(id, Sport.WALK, 0, 0)
        recorder.gpsReady(0, 0)
        recorder.onSample(LocationSample(1_000, 1_000, 45.0, 9.0, 5.0))
        old.createRrMetadata(checkNotNull(recorder.currentMetadata()))
        old.appendRrInterval(id, RrInterval(1_000, 1_000, 800))
        old.appendSynapse(id, SynapseSidecarKind.RAW, byteArrayOf(1, 2, 3))
        old.markSimulated(id)
        recorder.stop(3_000, 3_000)
    }

    private fun import(granted: Set<String> = all) = importEverythingFrom(new, export.toString(), granted)

    @Test
    fun whatWasExportedComesBackByteForByteWithItsSummary() {
        recorded("a1")
        exportEverythingTo(old, null, export.toString())

        assertEquals(AllImported(imported = 1, alreadyThere = 0, rejected = 0, heldBack = 0), import())

        assertContentEquals(old.readRaw("a1"), new.readRaw("a1"))
        assertContentEquals(old.readRrRaw("a1"), new.readRrRaw("a1"))
        assertContentEquals(byteArrayOf(1, 2, 3), new.readSynapse("a1", SynapseSidecarKind.RAW))
        assertTrue(new.isSimulated("a1"))
        assertEquals(old.localSummaryOf("a1"), new.readLocalSummary("a1"))
        assertEquals(listOf("a1"), new.activityIds())
    }

    @Test
    fun theFolderThatHoldsTheExtractedFolderWorksToo() {
        recorded("a1")
        exportEverythingTo(old, null, Path(export, "averyn-export").toString())

        assertEquals(1, import().imported)
    }

    @Test
    fun anActivityAlreadyThereIsNeverOverwritten() {
        recorded("a1")
        exportEverythingTo(old, null, export.toString())
        import()
        Path(export, "raw", "a1.jsonl").appendText("SAMPLE changed\n")

        assertEquals(AllImported(imported = 0, alreadyThere = 1, rejected = 0, heldBack = 0), import())
        assertContentEquals(old.readRaw("a1"), new.readRaw("a1"))
    }

    @Test
    fun healthDataWaitsForItsConsentAndComesWithASecondImport() {
        recorded("a1")
        exportEverythingTo(old, null, export.toString())

        assertEquals(AllImported(imported = 1, alreadyThere = 0, rejected = 0, heldBack = 2), import(emptySet()))
        assertFalse(new.hasRr("a1"))
        assertFalse(new.hasSynapse("a1", SynapseSidecarKind.RAW))

        assertEquals(0, import().heldBack)
        assertTrue(new.hasRr("a1"))
        assertTrue(new.hasSynapse("a1", SynapseSidecarKind.RAW))
    }

    @Test
    fun whatIsNotAnActivityOfTheExportIsLeftOut() {
        recorded("a1")
        exportEverythingTo(old, null, export.toString())
        val raw = Path(export, "raw")
        Path(raw, "broken.jsonl").writeText("not an activity\n")
        // Its header names another activity: a renamed file.
        Path(raw, "other.jsonl").writeText(old.readRaw("a1").decodeToString())
        Path(raw, "bad name.jsonl").writeText(old.readRaw("a1").decodeToString())
        Path(raw, "x.rr.jsonl").writeText("META {}\n")

        val result = import()

        assertEquals(AllImported(imported = 1, alreadyThere = 0, rejected = 4, heldBack = 0), result)
        assertEquals(listOf("a1"), new.activityIds())
        assertEquals(0, SystemFileSystem.list(newDir).count { it.name.endsWith(".part") })
    }

    @Test
    fun aFileOverTheCapOfItsKindIsLeftOut() {
        recorded("a1")
        exportEverythingTo(old, null, export.toString())
        SystemFileSystem.sink(Path(export, "synapse", "a1.synapse.bin")).buffered().use {
            it.write(ByteArray(SynapseSidecarKind.FEATURES.maxBytes.toInt() + 1))
        }

        assertEquals(1, import().rejected)
        assertFalse(new.hasSynapse("a1", SynapseSidecarKind.FEATURES))
    }

    @Test
    fun theFieldsOfTheBandThatHaveNoConsentArriveBlank() {
        recorded("a1")
        val frame = ByteArray(SYNAPSE_FEATURE_BYTES) { 1 }.also { it[0] = 2 }
        old.appendSynapse("a1", SynapseSidecarKind.FEATURES, encodeSynapseSidecarRecord(0, frame))
        exportEverythingTo(old, null, export.toString())

        import(setOf("signal_quality"))

        val stored = readSynapseSidecar(new.readSynapse("a1", SynapseSidecarKind.FEATURES)).records.single().frame
        assertEquals(0xFF.toByte(), stored[16], "the stress class")
        assertEquals(1, stored[1], "what signal_quality covers stays")
    }

    @Test
    fun aFolderWithNoExportImportsNothing() {
        assertEquals(AllImported(imported = 0, alreadyThere = 0, rejected = 0, heldBack = 0), import())
    }
}
