package dev.averyn.android

import dev.averyn.android.ble.ChosenSensor
import dev.averyn.android.ble.FoundSensor
import kotlin.test.Test
import kotlin.test.assertEquals

class SensorsScreenTest {
    private fun found(
        address: String,
        rssi: Int,
        name: String? = null,
    ) = FoundSensor(ChosenSensor(address, name, isBand = false), rssi)

    @Test
    fun theListHasOneRowPerSensorTheNearestFirst() {
        val list = listOf(found("A", -90), found("B", -50), found("A", -40)).fold(emptyList(), ::foundSoFar)
        assertEquals(listOf("A" to -40, "B" to -50), list.map { it.sensor.address to it.rssi })
    }

    @Test
    fun aNameHeardOnceStaysWhenTheNextReportHasNone() {
        val list = listOf(found("A", -50, "Strap"), found("A", -55)).fold(emptyList(), ::foundSoFar)
        assertEquals(listOf("Strap" to -55), list.map { it.sensor.name to it.rssi })
    }

    @Test
    fun theDistanceIsSaidInWords() {
        assertEquals(
            listOf(R.string.sensors_signal_near, R.string.sensors_signal_room, R.string.sensors_signal_far),
            listOf(-45, -70, -95).map(::signalText),
        )
    }
}
