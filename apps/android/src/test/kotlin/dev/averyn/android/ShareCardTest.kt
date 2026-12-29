package dev.averyn.android

import dev.averyn.analysis.analyzeActivity
import dev.averyn.client.FinishedSummary
import dev.averyn.client.SummaryPlace
import dev.averyn.client.UnitFormat
import dev.averyn.domain.Sport
import dev.averyn.metrics.ActivityMetrics
import kotlin.test.Test
import kotlin.test.assertEquals

class ShareCardTest {
    private val run =
        FinishedSummary(
            activityId = "a",
            sport = Sport.RUN,
            startedAtMs = 0,
            distanceM = 10_000.0,
            elapsedMs = 3_700_000,
            movingMs = 3_600_000,
            paceSecPerKm = 360.0,
            avgHrBpm = 150,
            qualityGrade = "GOOD",
            samplesLost = 0,
            splitLengthM = 1000.0,
            splits = emptyList(),
            route = null,
            routeLines = emptyList(),
            routeHidden = false,
            place = SummaryPlace.ONLY_ON_PHONE,
            analysis = analyzeActivity(Sport.RUN, emptyList(), emptyList(), ActivityMetrics().snapshot()),
        )

    @Test
    fun theCardHasTheMainNumbersAndNeverTheHeartRate() {
        assertEquals(listOf("10.00 km", "1:00:00", "6:00 /km"), cardNumbers(run, UnitFormat()))
    }

    @Test
    fun aRideShowsItsSpeedAndAnActivityThatDidNotMoveNoRate() {
        assertEquals("10.0 km/h", cardNumbers(run.copy(sport = Sport.RIDE), UnitFormat()).last())
        val still = run.copy(distanceM = 0.0, movingMs = 0, paceSecPerKm = null)
        assertEquals(listOf("0 m", "0:00"), cardNumbers(still, UnitFormat()))
        assertEquals(listOf("0 m", "0:00"), cardNumbers(still.copy(sport = Sport.RIDE), UnitFormat()))
    }
}
