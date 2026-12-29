package dev.averyn.client

import dev.averyn.api.PrivacyZone
import dev.averyn.api.PrivacyZones
import dev.averyn.domain.LocationSample
import dev.averyn.domain.Sport
import dev.averyn.sensors.HeartRateSample
import dev.averyn.tracking.ActivityRecorder
import dev.averyn.tracking.ActivityStore
import kotlinx.io.files.Path
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The summary right after an activity (TDD-0015 U4): computed from the file, with no account. */
class FinishedSummaryTest {
    private lateinit var dir: Path
    private lateinit var store: ActivityStore

    @BeforeTest
    fun setUp() {
        dir = createTestDir("averyn-summary-test")
        store = ActivityStore(dir)
    }

    @AfterTest
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun at(index: Int) = index * 4_000L

    /** A fix every 4 s, 11 m apart to the north (about 2.8 m/s), starting at 45.0, 9.0. */
    private fun fix(index: Int) = LocationSample(1_000 + at(index), at(index), 45.0 + index * 0.0001, 9.0, 5.0)

    private fun run(
        id: String,
        samples: Int,
        withHeartRate: Boolean = false,
        pauseAfter: Int? = null,
    ) {
        val recorder = ActivityRecorder(store)
        recorder.start(id, Sport.RUN, 0, 1_000)
        recorder.gpsReady(0, 1_000)
        var pauseMs = 0L
        for (i in 0 until samples) {
            if (i == pauseAfter) {
                recorder.pause(at(i), 1_000 + at(i))
                pauseMs = 60_000
                recorder.resume(at(i) + pauseMs, 1_000 + at(i) + pauseMs)
            }
            val sample = fix(i)
            val shifted =
                sample.copy(timeMs = sample.timeMs + pauseMs, elapsedRealtimeMs = sample.elapsedRealtimeMs + pauseMs)
            recorder.onSample(shifted)
            if (withHeartRate) recorder.onHeartRate(HeartRateSample(shifted.timeMs, shifted.elapsedRealtimeMs, 150))
        }
        recorder.stop(at(samples) + pauseMs, 1_000 + at(samples) + pauseMs)
    }

    @Test
    fun `a finished run has its numbers and splits and its route with no account`() {
        run("a", samples = 130)
        val summary = assertNotNull(finishedSummaryOf(store, "a", PrivacyZones(), null))
        assertEquals(Sport.RUN, summary.sport)
        assertTrue(summary.distanceM in 1_300.0..1_500.0, "distance ${summary.distanceM}")
        assertTrue(summary.splits.size >= 2)
        assertFalse(summary.splits.first().partial)
        assertTrue(summary.splits.last().partial)
        assertEquals(1_000.0, summary.splitLengthM)
        assertNotNull(summary.route)
        assertFalse(summary.routeHidden)
        assertNull(summary.avgHrBpm)
        assertEquals(0, summary.samplesLost)
        assertEquals(SummaryPlace.ONLY_ON_PHONE, summary.place)
        assertNotNull(summary.paceSecPerKm)
    }

    @Test
    fun `the zones are cut from the maximum heart rate of the profile`() {
        run("z", samples = 130, withHeartRate = true)

        val without = assertNotNull(finishedSummaryOf(store, "z", PrivacyZones(), null))
        val with = assertNotNull(finishedSummaryOf(store, "z", PrivacyZones(), null, maxHrBpm = 200))

        assertNull(without.analysis.heartRateZones)
        val zones = assertNotNull(with.analysis.heartRateZones)
        assertTrue(zones.zones[2].timeMs > 0, "150 bpm of 200 is in zone 3")
    }

    @Test
    fun `the heart rate is shown only when there was one`() {
        run("hr", samples = 130, withHeartRate = true)
        val summary = assertNotNull(finishedSummaryOf(store, "hr", PrivacyZones(), null))
        assertEquals(150, summary.avgHrBpm)
        assertEquals(150, summary.splits.first().avgHrBpm)
    }

    @Test
    fun `a pause is not moving time and the run goes on after it`() {
        run("p", samples = 130, pauseAfter = 65)
        val summary = assertNotNull(finishedSummaryOf(store, "p", PrivacyZones(), null))
        assertTrue(summary.elapsedMs - summary.movingMs >= 60_000, "paused time is not moving time")
        assertTrue(summary.distanceM in 1_300.0..1_500.0, "distance ${summary.distanceM}")
    }

    @Test
    fun `a zone around the start cuts the route and leaves every number alone`() {
        run("z", samples = 130)
        val open = assertNotNull(finishedSummaryOf(store, "z", PrivacyZones(), null))
        val zone = PrivacyZones(listOf(PrivacyZone(latitude = 45.0, longitude = 9.0, radiusM = 200)))
        val cut = assertNotNull(finishedSummaryOf(store, "z", zone, null))
        assertTrue(cut.routeHidden)
        val route = assertNotNull(cut.route)
        // The route starts outside the zone: 200 m is about 0.0018 degrees of latitude.
        assertTrue(route.startLatitude > 45.0 + 0.0017, "the cut route starts at ${route.startLatitude}")
        assertTrue(cut.routeLines.flatten().all { it[1] > 45.0 + 0.0017 }, "the drawing shows a point of the zone")
        assertEquals(open.distanceM, cut.distanceM)
        assertEquals(open.movingMs, cut.movingMs)
        assertEquals(open.splits, cut.splits)
    }

    @Test
    fun `a zone that covers the whole run leaves no route and says it was hidden`() {
        run("all", samples = 130)
        val zone = PrivacyZones(listOf(PrivacyZone(latitude = 45.006, longitude = 9.0, radiusM = 2_000)))
        val summary = assertNotNull(finishedSummaryOf(store, "all", zone, null))
        assertNull(summary.route)
        assertTrue(summary.routeLines.isEmpty())
        assertTrue(summary.routeHidden)
        assertTrue(summary.distanceM > 1_000.0)
    }

    @Test
    fun `an activity that is not in the store has no summary`() {
        assertNull(finishedSummaryOf(store, "nope", PrivacyZones(), null))
    }

    @Test
    fun `the place follows the sync state`() {
        assertEquals(SummaryPlace.ONLY_ON_PHONE, (null as HistorySyncState?).toPlace())
        assertEquals(SummaryPlace.ONLY_ON_PHONE, HistorySyncState.LOCAL_ONLY.toPlace())
        assertEquals(SummaryPlace.ONLY_ON_PHONE, HistorySyncState.DELETED_ON_SERVER.toPlace())
        assertEquals(SummaryPlace.WAITING, HistorySyncState.QUEUED.toPlace())
        assertEquals(SummaryPlace.WAITING, HistorySyncState.UPLOADING.toPlace())
        assertEquals(SummaryPlace.SYNCED, HistorySyncState.SYNCED.toPlace())
        assertEquals(SummaryPlace.TROUBLE, HistorySyncState.FAILED_RETRYABLE.toPlace())
        assertEquals(SummaryPlace.TROUBLE, HistorySyncState.FAILED_PERMANENT.toPlace())
        assertEquals(SummaryPlace.TROUBLE, HistorySyncState.SERVER_FULL.toPlace())
    }
}
