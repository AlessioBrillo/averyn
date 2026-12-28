package dev.averyn.client

import kotlin.test.Test
import kotlin.test.assertEquals

class SignalRangeTest {
    private val whole = SignalRange(0.0, 60_000.0)

    @Test
    fun zoomingKeepsTheMiddleAndNeverLeavesTheRecording() {
        assertEquals(SignalRange(15_000.0, 45_000.0), whole.zoomed(0.5, 60_000.0))
        assertEquals(whole, SignalRange(15_000.0, 45_000.0).zoomed(4.0, 60_000.0))
        assertEquals(20.0, SignalRange(100.0, 130.0).zoomed(0.1, 60_000.0).let { it.toMs - it.fromMs })
    }

    @Test
    fun movingStopsAtTheEnds() {
        assertEquals(SignalRange(5_000.0, 15_000.0), SignalRange(0.0, 10_000.0).moved(0.5, 60_000.0))
        assertEquals(SignalRange(0.0, 10_000.0), SignalRange(2_000.0, 12_000.0).moved(-0.5, 60_000.0))
        assertEquals(SignalRange(50_000.0, 60_000.0), SignalRange(48_000.0, 58_000.0).moved(0.5, 60_000.0))
        assertEquals(whole, whole.moved(0.5, 60_000.0))
    }
}
