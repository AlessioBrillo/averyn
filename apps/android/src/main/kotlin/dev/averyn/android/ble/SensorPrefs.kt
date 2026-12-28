package dev.averyn.android.ble

import android.content.Context

/** The strap or band a person picked in the Sensors screen. */
data class ChosenSensor(
    val address: String,
    /** The name it advertises; null when it gives none. */
    val name: String?,
    /** It offers the services of a Synapse band. */
    val isBand: Boolean,
)

/** What a sensor says of itself (Device Information, 0x180A). Its serial number is not read: nothing needs it. */
data class SensorAbout(
    val maker: String? = null,
    val model: String? = null,
    val firmware: String? = null,
)

/** The choices about sensors, kept on this device only (settings, not health data). */
class SensorPrefs(
    context: Context,
) {
    private val prefs = context.getSharedPreferences("averyn_sensor", Context.MODE_PRIVATE)

    /** The one sensor the app may connect to; null until the person picks one, and again after "Forget". */
    var chosen: ChosenSensor?
        get() =
            prefs.getString("address", null)?.let {
                ChosenSensor(it, prefs.getString("name", null), prefs.getBoolean("is_band", false))
            }
        set(value) =
            prefs
                .edit()
                .remove("maker")
                .remove("model")
                .remove("firmware")
                .putString("address", value?.address)
                .putString("name", value?.name)
                .putBoolean("is_band", value?.isBand == true)
                .apply()

    /** Of the [chosen] sensor, once a connection has read it. */
    var about: SensorAbout
        get() =
            SensorAbout(
                maker = prefs.getString("maker", null),
                model = prefs.getString("model", null),
                firmware = prefs.getString("firmware", null),
            )
        set(value) =
            prefs
                .edit()
                .putString("maker", value.maker)
                .putString("model", value.model)
                .putString("firmware", value.firmware)
                .apply()

    /** The raw signals of a band may go up over mobile data; without it they wait for an unmetered network. */
    var rawOnMobile: Boolean
        get() = prefs.getBoolean("raw_on_mobile", false)
        set(value) = prefs.edit().putBoolean("raw_on_mobile", value).apply()
}
