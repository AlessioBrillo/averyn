package dev.averyn.campaign

import dev.averyn.backend.imports.ImportedHeartRate
import dev.averyn.domain.LocationSample
import dev.averyn.domain.Sport
import dev.averyn.sensors.HeartRateSample
import dev.averyn.tracking.ActivityRecorder
import dev.averyn.tracking.ActivityStore
import dev.averyn.tracking.DeviceInfo
import dev.averyn.tracking.DistanceReport
import dev.averyn.tracking.GpxCheck
import dev.averyn.tracking.ProcessExit
import dev.averyn.tracking.toJson
import kotlinx.io.files.Path
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EvaluateTest {
    private val device =
        DeviceInfo("Pixel 8", "Android 15", "0.1.0", "Google", "abc1234", "PRECISE_ALWAYS", false, true)

    /** An exported diagnostics file of a 12-minute run with a strap that is silent for [silentMs] in the middle. */
    private fun export(
        bpm: Int,
        silentMs: Long = 0,
    ): String {
        val dir = Files.createTempDirectory("campaign-test").toFile()
        try {
            val recorder = ActivityRecorder(ActivityStore(Path(dir.path)))
            recorder.start("a1", Sport.RUN, 0, 0)
            recorder.gpsReady(0, 0)
            recorder.onSample(LocationSample(0, 0, 45.0, 9.0, 5.0))
            var t = 0L
            while (t <= 720_000) {
                val silent = silentMs > 0 && t in 300_000 until 300_000 + silentMs
                if (!silent) recorder.onHeartRate(HeartRateSample(t, t, bpm))
                t += 1_000
            }
            recorder.onSample(LocationSample(720_000, 720_000, 45.01, 9.0, 5.0))
            return recorder.stop(720_000, 720_000).diagnostics.toJson(device)
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun strap(
        bpm: Int,
        peak: Int = bpm,
    ) = List(721) { ImportedHeartRate(it * 1_000L, if (it == 360) peak else bpm) }

    @Test
    fun theExportOfTheAppIsReadBack() {
        val (report, d) = parseExport(export(bpm = 140))

        assertEquals("diagnostics-v10", report.formatVersion)
        assertEquals(140, report.heartRate?.avgBpm)
        assertEquals("Pixel 8", d.model)
    }

    @Test
    fun theProcessExitsOfTheExportAreListedAndAnOlderExportHasNone() {
        assertEquals(emptyList(), parseProcessExits(export(bpm = 140)))

        val exit = """{"atMs": 7, "reason": "ANR", "importance": 100}"""
        val withExits = export(bpm = 140).replace("\n}", ",\n\"processExits\": [$exit]\n}")

        assertEquals(listOf(ProcessExit(7, "ANR", 100)), parseProcessExits(withExits))
    }

    @Test
    fun s1TakesTheCheckOfTheAppWhenNobodySentTheRoute() {
        val export = export(bpm = 140)
        val (report, d) = parseExport(export)

        fun s1(
            check: GpxCheck?,
            schema: Boolean? = null,
        ) = evaluate("S1", Inputs(report, d, gpxValid = schema, gpxCheck = check))
            .checks
            .single { it.name.startsWith("GPX") }
            .ok

        assertNull(parseGpxCheck(export), "an export before v7 has none")
        val good = GpxCheck(wellFormed = true, segments = 1, points = report.recordingSamples, badPoints = 0)
        assertEquals(good, parseGpxCheck(report.toJson(d, null, good)))

        assertNull(s1(check = null))
        assertEquals(true, s1(good))
        assertEquals(false, s1(good.copy(wellFormed = false)))
        assertEquals(false, s1(good.copy(badPoints = 1)))
        assertEquals(false, s1(good.copy(points = good.points - 1)))
        assertEquals(false, s1(good, schema = false), "the schema decides when the file is there")
    }

    @Test
    fun theDistanceIsARowOfItsOwn() {
        val export = export(bpm = 140)
        val (report, d) = parseExport(export)
        val distances = DistanceReport(2_010.0, 1_990.0, 2_001.0, 2_002.0, 5.0, 100.0)
        val walked = report.copy(distanceM = 2_100.0)

        assertNull(parseDistances(export), "an export before v8 has none")
        assertEquals(distances, parseDistances(report.toJson(d, null, null, distances)))
        assertTrue(evaluate("S1", Inputs(walked, d)).checks.none { "distance" in it.name })

        fun s59(courseM: Double?) = evaluate("S59", Inputs(walked, d, referenceDistanceM = courseM)).verdict
        assertEquals(Verdict.MANUAL, s59(null))
        assertEquals(Verdict.FAIL, s59(2_000.0)) // 5 % too long
        assertEquals(Verdict.PASS, s59(2_090.0))
        assertEquals(Verdict.FAIL, s59(400.0), "too short a course proves nothing")

        val measured = Inputs(walked, d, referenceDistanceM = 2_000.0, distances = distances)
        val errors = checkNotNull(distanceErrors(measured))
        assertTrue("+5.00 %" in errors && "+0.05 %" in errors, errors)
    }

    @Test
    fun s15PassesWhenTheStrapAgreesWithinFiveBpmAndNoDropoutIsOver30Seconds() {
        val (report, d) = parseExport(export(bpm = 140))
        val ref = hrReference(strap(bpm = 143), 0, 720_000)
        val result = evaluate("S15", Inputs(report, d, hrReference = ref))

        assertEquals(Verdict.PASS, result.verdict, result.checks.joinToString { "${it.name}=${it.ok}" })
    }

    @Test
    fun s15FailsOnADisagreementAndOnALongDropout() {
        val (report, d) = parseExport(export(bpm = 140))
        assertEquals(
            Verdict.FAIL,
            evaluate("S15", Inputs(report, d, hrReference = hrReference(strap(bpm = 150), 0, 720_000))).verdict,
        )

        val (gappy, d2) = parseExport(export(bpm = 140, silentMs = 45_000))
        val dropout = evaluate("S15", Inputs(gappy, d2, hrReference = hrReference(strap(bpm = 140), 0, 720_000)))
        assertEquals(Verdict.FAIL, dropout.verdict)
        assertTrue(
            dropout.checks
                .single { it.ok == false }
                .name
                .contains("dropout"),
        )
    }

    @Test
    fun withoutTheStrapFileTheRowNeedsAPersonNotAGuess() {
        val (report, d) = parseExport(export(bpm = 140))

        assertEquals(Verdict.MANUAL, evaluate("S15", Inputs(report, d)).verdict)
    }

    /** An export of a run that was killed at 1.5 s and recovered at 5 s, as S5 reads it. */
    private fun exportWithKill(): String {
        val dir = Files.createTempDirectory("campaign-kill").toFile()
        try {
            val store = ActivityStore(Path(dir.path))
            val first = ActivityRecorder(store)
            first.start("a1", Sport.RUN, 0, 0)
            first.gpsReady(0, 0)
            first.onSample(LocationSample(0, 0, 45.0, 9.0, 5.0))
            first.onSample(LocationSample(1_000, 1_000, 45.0001, 9.0, 5.0))
            val second = ActivityRecorder(store)
            second.recover("a1", 5_000, 5_000)
            second.onSample(LocationSample(5_500, 5_500, 45.0002, 9.0, 5.0))
            return second.stop(6_000, 6_000).diagnostics.toJson(device)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun s5ReadsTheFirstRecoveryGapAndTheKillInstantInEitherFormat() {
        val (report, d) = parseExport(exportWithKill())

        val near = evaluate("S5", Inputs(report, d, killAtMs = parseKillAt("1500")))
        assertEquals(Verdict.PASS, near.verdict, near.checks.joinToString { "${it.name}=${it.ok}" })
        val far = evaluate("S5", Inputs(report, d, killAtMs = parseKillAt("1970-01-01T00:00:03Z")))
        assertEquals(Verdict.FAIL, far.verdict)
        assertEquals(parseKillAt("1970-01-01T00:00:01.5Z"), parseKillAt("1500"))
    }

    @Test
    fun theKillInstantComesFromThePhoneOnlyWhenTheReportNamesOne() {
        val (report, d) = parseExport(exportWithKill()) // last sample at 1 s, recovered at 5 s

        fun exits(vararg at: Long) = at.map { ProcessExit(it, "USER_REQUESTED", 125) }
        assertEquals(1_400, killFromExits(report, exits(1_400)))
        assertEquals(1_400, killFromExits(report, exits(1_400, 9_000)), "one after the recovery is another story")
        assertNull(killFromExits(report, exits(1_400, 3_000)))
        assertNull(killFromExits(report, exits(9_000)))
        assertNull(killFromExits(report, emptyList()))
        assertEquals(Verdict.PASS, evaluate("S5", Inputs(report, d, killAtMs = 1_400)).verdict)
    }

    /** What a tester sends must not say where they were (docs/testing/tester-kit.md). */
    @Test
    fun theExportedDiagnosticsHoldNoCoordinate() {
        val json = exportWithKill()

        assertTrue("latitude" !in json && "longitude" !in json)
        assertTrue("45.0" !in json, "the latitude of the samples")
    }

    @Test
    fun s29NeverPassesOnTheNumbersAloneBecauseThreeCriteriaAreReadByAPerson() {
        val (report, d) = parseExport(export(bpm = 140))
        val ref = hrReference(strap(bpm = 141), 0, 720_000)

        assertEquals(Verdict.PASS, evaluate("S15", Inputs(report, d, hrReference = ref)).verdict)
        assertEquals(Verdict.MANUAL, evaluate("S29", Inputs(report, d, hrReference = ref)).verdict)
    }

    @Test
    fun aLongGapInS2IsForAPersonBecauseKnownSignalLossIsExcluded() {
        val (report, d) = parseExport(export(bpm = 140)) // GPS fixes 12 minutes apart

        val gap = evaluate("S2", Inputs(report, d)).checks.single { it.name.startsWith("no gap") }

        assertEquals(null, gap.ok)
    }

    @Test
    fun theRowsOfTheDiagnosticsAreDecidedByNumber() {
        val (report, d) = parseExport(export(bpm = 140))

        assertEquals(Verdict.FAIL, evaluate("S3", Inputs(report, d)).verdict) // no pause was made
        assertEquals(Verdict.FAIL, evaluate("S11", Inputs(report, d)).verdict) // 12 min is not 3 h
        assertEquals(Verdict.FAIL, evaluate("S19", Inputs(report, d)).verdict) // 12 min is not 30 min
        assertTrue(evaluate("S8", Inputs(report, d)).checks.any { it.name.contains("saver") && it.ok == true })
        assertEquals(Verdict.FAIL, evaluate("S10", Inputs(report, d)).verdict) // never recovered
    }

    @Test
    fun aRowWithoutAMachineCheckIsManual() {
        val (report, d) = parseExport(export(bpm = 140))

        assertEquals(Verdict.MANUAL, evaluate("S47", Inputs(report, d)).verdict)
    }

    @Test
    fun theRowRendersForTheResultsTable() {
        val (report, d) = parseExport(export(bpm = 140))
        val input = Inputs(report, d, hrReference = hrReference(strap(bpm = 141), 0, 720_000))
        val text = render(evaluate("S15", input), input, "2026-11-09")

        assertTrue(text.startsWith("| 2026-11-09 | Pixel 8 | Android 15 | 0.1.0 / abc1234 | S15 | 12 min |"), text)
        assertTrue(text.contains("| PASS |"), text)
    }

    @Test
    fun aGpxIsCheckedAgainstTheSchemaAndABrokenOneIsNotAnError() {
        val xsd = File("../../tests/gps-fixtures/schema/gpx-1.1.xsd")
        assertTrue(xsd.isFile, "run from tools/campaign: ${xsd.absolutePath}")
        val good = File.createTempFile("good", ".gpx")
        val bad = File.createTempFile("bad", ".gpx")
        try {
            good.writeText(
                """<?xml version="1.0"?><gpx version="1.1" creator="t" xmlns="http://www.topografix.com/GPX/1/1">""" +
                    """<trk><trkseg><trkpt lat="45.0" lon="9.0"><time>2026-11-09T10:00:00Z</time></trkpt></trkseg></trk></gpx>""",
            )
            bad.writeText("<gpx><not-closed>")

            assertTrue(validGpx(good, xsd))
            assertEquals(false, validGpx(bad, xsd))
        } finally {
            good.delete()
            bad.delete()
        }
    }
}
