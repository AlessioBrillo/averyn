package dev.averyn.android

import kotlin.test.Test
import kotlin.test.assertEquals

class OptionalPermissionsTest {
    @Test
    fun asksOnlyForWhatTheVersionHasAndWhatIsMissing() {
        // Android 11: neither notifications nor Bluetooth permissions exist.
        assertEquals(emptyList(), optionalPermissionsMissing(30) { false })
        // Android 12: Bluetooth only.
        assertEquals(
            listOf("android.permission.BLUETOOTH_SCAN", "android.permission.BLUETOOTH_CONNECT"),
            optionalPermissionsMissing(31) { false },
        )
        // Android 14 with the Bluetooth ones already granted: only the notifications.
        assertEquals(
            listOf("android.permission.POST_NOTIFICATIONS"),
            optionalPermissionsMissing(34) { it.contains("BLUETOOTH") },
        )
        assertEquals(emptyList(), optionalPermissionsMissing(34) { true })
    }

    @Test
    fun backgroundLocationIsAskedOnlyWhereItExistsAfterThePreciseOneAndWhenMissing() {
        assertEquals(false, backgroundLocationWanted(28, hasPreciseLocation = true, backgroundGranted = false))
        assertEquals(false, backgroundLocationWanted(34, hasPreciseLocation = false, backgroundGranted = false))
        assertEquals(false, backgroundLocationWanted(34, hasPreciseLocation = true, backgroundGranted = true))
        assertEquals(true, backgroundLocationWanted(29, hasPreciseLocation = true, backgroundGranted = false))
        assertEquals(true, backgroundLocationWanted(34, hasPreciseLocation = true, backgroundGranted = false))
    }

    @Test
    fun beforeAndroid12TheSearchForASensorNeedsTheLocation() {
        val location = listOf("android.permission.ACCESS_FINE_LOCATION")
        assertEquals(location, bluetoothPermissions(26).toList())
        assertEquals(location, bluetoothPermissions(30).toList())
        assertEquals(
            listOf("android.permission.BLUETOOTH_SCAN", "android.permission.BLUETOOTH_CONNECT"),
            bluetoothPermissions(31).toList(),
        )
    }
}
