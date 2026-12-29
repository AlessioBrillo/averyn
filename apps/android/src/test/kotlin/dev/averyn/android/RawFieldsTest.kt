package dev.averyn.android

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RawFieldsTest {
    @Test
    fun theHeightAboveTheSeaIsTheOneOfTheEllipsoidMinusTheSeparation() {
        assertEquals(100.12, heightAboveSea(147.4567, 47.3401))
        assertEquals(-3.0, heightAboveSea(44.0, 47.0)) // below the sea is a height
        assertNull(heightAboveSea(Double.NaN, 47.0))
    }

    @Test
    fun theSeparationOfAnotherCountryIsNotUsed() {
        assertEquals(true, separationUsable(1_500f), "the next kilometre is being asked for: no hole in the climb")
        assertEquals(false, separationUsable(9_600_000f), "the city left behind by a flight")
        assertEquals(false, separationUsable(null))
    }
}
