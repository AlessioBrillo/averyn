package dev.averyn.android

import kotlin.test.Test
import kotlin.test.assertEquals

class ProcessExitsTest {
    @Test
    fun theReasonsThatKillARecordingHaveFixedNames() {
        assertEquals("SIGNALED", exitReasonName(2))
        assertEquals("LOW_MEMORY", exitReasonName(3))
        assertEquals("CRASH", exitReasonName(4))
        assertEquals("CRASH_NATIVE", exitReasonName(5))
        assertEquals("ANR", exitReasonName(6))
        assertEquals("USER_REQUESTED", exitReasonName(10))
        assertEquals("FREEZER", exitReasonName(14))
    }

    @Test
    fun aReasonThatIsNotKnownIsOtherNotANumber() {
        assertEquals("UNKNOWN", exitReasonName(0))
        assertEquals("OTHER", exitReasonName(13))
        assertEquals("OTHER", exitReasonName(99))
    }
}
