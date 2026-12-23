package dev.averyn.android

import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals

class ProgressScreenTest {
    @Test
    fun theBarsArePartsOfTheHighestAndNothingIsNoBar() {
        assertEquals(listOf(0f, 0.5f, 1f), barHeights(listOf(0.0, 5_000.0, 10_000.0)))
        assertEquals(listOf(0f, 0f), barHeights(listOf(0.0, 0.0)))
    }

    @Test
    fun aMonthStartsUnderItsWeekdayAndEveryRowHasSevenDays() {
        // November 2026 starts on a Sunday and has 30 days: six rows.
        val weeks = monthWeeks(YearMonth.of(2026, 11))
        assertEquals(6, weeks.size)
        assertEquals(listOf(7), weeks.map { it.size }.distinct())
        assertEquals(1, weeks[0][6]?.dayOfMonth)
        assertEquals(null, weeks[0][5])
        assertEquals(30, weeks.flatten().count { it != null })
    }
}
