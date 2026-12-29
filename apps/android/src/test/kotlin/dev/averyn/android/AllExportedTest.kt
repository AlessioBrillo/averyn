package dev.averyn.android

import dev.averyn.domain.LocationSample
import dev.averyn.domain.Sport
import dev.averyn.sensors.RrInterval
import dev.averyn.tracking.ActivityRecorder
import dev.averyn.tracking.ActivityStore
import dev.averyn.tracking.AllExported
import kotlinx.io.files.Path
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.zip.ZipInputStream
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class AllExportedTest {
    private val dir = createTempDirectory("averyn-export-all").toFile()
    private val store = ActivityStore(Path(dir.path))

    @AfterTest
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun recording(id: String) =
        ActivityRecorder(store).apply {
            start(id, Sport.WALK, 0, 0)
            gpsReady(0, 0)
            onSample(LocationSample(1_000, 1_000, 45.0, 9.0, 5.0))
            onSample(LocationSample(2_000, 2_000, 45.0001, 9.0, 5.0))
        }

    private fun export(exceptId: String? = null): Pair<AllExported, Map<String, ByteArray>> {
        val out = ByteArrayOutputStream()
        val result = writeEverything(store, exceptId, out)
        val files = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { zip ->
            generateSequence { zip.nextEntry }.forEach { files[it.name] = zip.readBytes() }
        }
        return result to files
    }

    @Test
    fun everyActivityIsThereAsItIsAndAsAGpxButTheOneBeingRecorded() {
        recording("a1").also { store.createRrMetadata(checkNotNull(it.currentMetadata())) }.stop(3_000, 3_000)
        store.appendRrInterval("a1", RrInterval(1_000, 1_000, 800))
        recording("live")

        val (result, files) = export(exceptId = "live")

        assertEquals(AllExported(activities = 1, incomplete = 0), result)
        assertEquals(setOf("raw/a1.jsonl", "gpx/a1.gpx", "rr/a1.rr.jsonl"), files.keys)
        assertContentEquals(File(dir, "a1.jsonl").readBytes(), files["raw/a1.jsonl"])
        assertEquals(2, checkGpx(ByteArrayInputStream(files["gpx/a1.gpx"])).points)
    }

    @Test
    fun aDamagedActivityIsCountedKeepsItsRawFileAndDoesNotStopTheOthers() {
        File(dir, "broken.jsonl").writeText("not an activity\n")
        recording("good").stop(3_000, 3_000)

        val (result, files) = export()

        assertEquals(AllExported(activities = 2, incomplete = 1), result)
        assertEquals(setOf("raw/broken.jsonl", "raw/good.jsonl", "gpx/good.gpx"), files.keys)
    }

    @Test
    fun aPhoneWithNothingGivesAnEmptyZipAndADiskThatRefusesIsAFailure() {
        assertTrue(export().second.isEmpty())

        recording("a1").stop(3_000, 3_000)
        val full =
            object : OutputStream() {
                override fun write(b: Int) = throw IOException("no space left")
            }
        assertFailsWith<IOException> { writeEverything(store, null, full) }
    }
}
