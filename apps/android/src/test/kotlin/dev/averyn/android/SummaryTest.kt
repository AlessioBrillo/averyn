package dev.averyn.android

import dev.averyn.api.UnitSystem
import dev.averyn.client.SummarySplit
import dev.averyn.client.UnitFormat
import kotlin.test.Test
import kotlin.test.assertEquals

class SummaryTest {
    private val split =
        SummarySplit(
            index = 1,
            lengthM = 1000.0,
            movingMs = 330_000,
            avgSpeedMps = 1000.0 / 330,
            paceSecPerKm = 330.0,
            avgHrBpm = 142,
            partial = false,
        )

    @Test
    fun aSplitIsWrittenInTheUnitsOfTheProfile() {
        assertEquals("1 · 1.00 km · 5:30 · 5:30 /km · 142 bpm", splitLine(split, UnitFormat(), "partial"))
        assertEquals(
            "1 · 0.62 mi · 5:30 · 8:51 /mi · 142 bpm",
            splitLine(split, UnitFormat(UnitSystem.IMPERIAL), "partial"),
        )
    }

    @Test
    fun whatASplitLacksIsLeftOut() {
        val last = split.copy(index = 2, lengthM = 300.0, paceSecPerKm = null, avgHrBpm = null, partial = true)
        assertEquals("2 · 300 m · 5:30 · partial", splitLine(last, UnitFormat(), "partial"))
    }
}
