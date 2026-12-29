package dev.averyn.tracking

import dev.averyn.domain.LocationSample
import dev.averyn.domain.Sport
import dev.averyn.sensors.RrInterval
import kotlinx.io.files.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExportAllTest {
    private val dir = createTestDir("export-all")
    private val out = createTestDir("export-all-out")
    private val store = ActivityStore(dir)

    @AfterTest
    fun tearDown() {
        dir.deleteRecursively()
        out.deleteRecursively()
    }

    private fun recording(id: String) =
        ActivityRecorder(store).apply {
            start(id, Sport.WALK, 0, 0)
            gpsReady(0, 0)
            onSample(LocationSample(1_000, 1_000, 45.0, 9.0, 5.0))
        }

    @Test
    fun theDirectoryHoldsTheFilesOfEveryActivityButTheOneBeingRecorded() {
        recording("a1").also { store.createRrMetadata(checkNotNull(it.currentMetadata())) }.stop(3_000, 3_000)
        store.appendRrInterval("a1", RrInterval(1_000, 1_000, 800))
        store.appendSynapse("a1", SynapseSidecarKind.RAW, byteArrayOf(1, 2, 3))
        recording("live")

        val result = exportEverythingTo(store, "live", out.toString())

        assertEquals(AllExported(activities = 1, incomplete = 0), result)
        assertEquals(
            listOf("gpx/a1.gpx", "raw/a1.jsonl", "rr/a1.rr.jsonl", "synapse/a1.synapse-raw.bin"),
            out
                .filesUnder()
                .map {
                    it
                        .toString()
                        .removePrefix("$out")
                        .replace('\\', '/')
                        .trimStart('/')
                }.sorted(),
        )
        assertContentEquals(store.readRaw("a1"), Path(out, "raw", "a1.jsonl").readBytes())
    }

    @Test
    fun aSimulatedActivityIsMarkedInTheExportIsNoWorkoutAndItsMarkGoesWithIt() {
        recording("sim").stop(3_000, 3_000)
        assertNotNull(store.workoutExport("sim"))
        store.markSimulated("sim")
        val names = mutableListOf<String>()

        forEachExportFile(store, null) { name, _ -> names += name }

        assertTrue("synapse/sim.simulated" in names)
        assertNull(store.workoutExport("sim"))
        assertEquals(listOf("sim"), store.activityIds())
        store.delete("sim")
        assertFalse(store.isSimulated("sim"))
    }

    @Test
    fun aDamagedActivityIsCountedAndDoesNotStopTheOthers() {
        Path(dir, "broken.jsonl").writeText("not an activity\n")
        recording("good").stop(3_000, 3_000)
        val names = mutableListOf<String>()

        val result = forEachExportFile(store, null) { name, _ -> names += name }

        assertEquals(AllExported(activities = 2, incomplete = 1), result)
        assertEquals(setOf("raw/broken.jsonl", "raw/good.jsonl", "gpx/good.gpx"), names.toSet())
    }

    @Test
    fun anOldPressureReadingIsNotUsed() {
        assertEquals(1013.25, freshPressure(1013.254, atMs = 1_000, nowMs = 2_000))
        assertNull(freshPressure(1013.0, atMs = 1_000, nowMs = 1_000 + PRESSURE_OLD_MS))
        assertNull(freshPressure(1013.0, atMs = 0, nowMs = 100))
    }
}
