package dev.averyn.android

import dev.averyn.api.UnitSystem
import dev.averyn.client.UnitFormat
import dev.averyn.domain.ActivityState
import dev.averyn.metrics.ActivityMetrics
import dev.averyn.tracking.SplitCue
import kotlin.test.Test
import kotlin.test.assertEquals

class LiveScreenTest {
    private val moving = ActivityMetrics().snapshot().copy(movingMs = 60_000, currentSpeedMps = 3.0)

    @Test
    fun theClockGoesOnBetweenFixesOnlyWhileThePersonMoves() {
        assertEquals(63_000, shownMovingMs(ActivityState.RECORDING, moving, 3_000))
        assertEquals(60_000, shownMovingMs(ActivityState.PAUSED, moving, 3_000))
        assertEquals(60_000, shownMovingMs(ActivityState.RECORDING, moving.copy(currentSpeedMps = 0.1), 3_000))
        assertEquals(60_000, shownMovingMs(ActivityState.RECORDING, moving, -5))
    }

    @Test
    fun theLastSplitIsThePaceOfItsOwnUnit() {
        val km = SplitCue(1, 300_000, 300_000, splitUnitM(UnitSystem.METRIC))
        val mile = SplitCue(1, 480_000, 480_000, splitUnitM(UnitSystem.IMPERIAL))
        assertEquals("5:00 /km", UnitFormat(UnitSystem.METRIC).pace(splitPaceSecPerKm(km)))
        assertEquals("8:00 /mi", UnitFormat(UnitSystem.IMPERIAL).pace(splitPaceSecPerKm(mile)))
    }
}
