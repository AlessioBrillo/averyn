package dev.averyn.android

import dev.averyn.domain.LocationSample
import dev.averyn.domain.Sport
import dev.averyn.tracking.ActivityRecorder
import dev.averyn.tracking.ActivityStore
import dev.averyn.tracking.DeviceInfo
import dev.averyn.tracking.GpxCheck
import dev.averyn.tracking.diagnosticsOf
import dev.averyn.tracking.distanceReportOf
import dev.averyn.tracking.toJson
import kotlinx.io.files.Path
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GpxSelfCheckTest {
    private val dir = createTempDirectory("averyn-gpx-check").toFile()
    private val store = ActivityStore(Path(dir.path))

    @AfterTest
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun sample(t: Long) = LocationSample(t, t, 45.123456 + t / 1e8, 9.654321, 5.0, altitudeM = 100.0)

    /** Two fixes, a pause with one more, two fixes. */
    private fun recorder() =
        ActivityRecorder(store).apply {
            start("a1", Sport.WALK, 0, 0)
            gpsReady(0, 0)
            onSample(sample(1_000))
            onSample(sample(2_000))
            pause(2_500, 2_500)
            onSample(sample(3_000))
            resume(3_500, 3_500)
            onSample(sample(4_000))
            onSample(sample(5_000))
        }

    private fun recordingSamples() = checkNotNull(store.diagnosticsOf("a1")).recordingSamples

    @Test
    fun aRecordingWithAPauseIsWholeAndHasTwoSegments() {
        recorder().stop(6_000, 6_000)

        val check = checkOwnGpx(store, "a1")

        assertEquals(GpxCheck(wellFormed = true, segments = 2, points = 4, badPoints = 0), check)
        assertTrue(check.isGood(recordingSamples()))
    }

    @Test
    fun aRecordingCutByAKillAndRecoveredIsStillWhole() {
        recorder()
        File(dir, "a1.jsonl").appendText("SAMPLE {\"timeMs\":60") // the process died in the middle of a line
        ActivityRecorder(store).apply {
            recover("a1", 9_000, 9_000)
            onSample(sample(10_000))
            stop(11_000, 11_000)
        }

        val check = checkOwnGpx(store, "a1")

        assertEquals(5, check.points)
        assertTrue(check.isGood(recordingSamples()))
    }

    @Test
    fun anActivityWithNoPointIsAWholeFileWithNothingInIt() {
        ActivityRecorder(store).apply {
            start("a1", Sport.WALK, 0, 0)
            gpsReady(0, 0)
            stop(1_000, 1_000)
        }
        assertEquals(GpxCheck(wellFormed = true, segments = 0, points = 0, badPoints = 0), checkOwnGpx(store, "a1"))
    }

    @Test
    fun aBrokenFileAndBadPointsAreFound() {
        val point = """<trkpt lat="45" lon="9"><time>2026-12-24T10:00:00Z</time></trkpt>"""

        fun check(points: String) = checkGpx("<gpx><trk><trkseg>$points</trkseg></trk></gpx>".byteInputStream())

        assertEquals(0, check(point).badPoints)
        assertEquals(1, check(point.replace("45", "95")).badPoints)
        assertEquals(1, check(point.replace("2026", "x")).badPoints)
        assertEquals(1, check(point + """<trkpt lat="45" lon="9"/>""").badPoints)
        assertFalse(checkGpx("<gpx><trk><trkseg>$point".byteInputStream()).wellFormed)
    }

    @Test
    fun theReportHoldsNoCoordinate() {
        recorder().stop(6_000, 6_000)
        val device = DeviceInfo("Pixel", "14", "0.0.1", "Google", "abc", "PRECISE_ALWAYS", false, true)

        val report = checkNotNull(store.diagnosticsOf("a1"))
        val json = report.toJson(device, emptyList(), checkOwnGpx(store, "a1"), store.distanceReportOf("a1"))

        assertTrue("\"gpxCheck\"" in json)
        assertTrue("\"gatedM\"" in json)
        for (secret in listOf("45.12", "9.654", "latitude", "longitude")) assertFalse(secret in json, secret)
    }
}
