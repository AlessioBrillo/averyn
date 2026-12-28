package dev.averyn.android

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import dev.averyn.tracking.ALTITUDE_WGS84
import dev.averyn.tracking.DeviceInfo
import dev.averyn.tracking.RecordingOrigin
import java.util.TimeZone

/** Before Android 12 a Bluetooth scan finds nothing while the location of the phone is off. */
internal fun scanNeedsLocationOn(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.S &&
        !LocationManagerCompat.isLocationEnabled(context.getSystemService(LocationManager::class.java))

/** Precise location is what recording needs; `ACCESS_COARSE_LOCATION` alone (the "approximate" grant) is not enough. */
internal fun hasPreciseLocation(context: Context) =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

private fun hasApproximateLocation(context: Context) =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

/** The vocabulary of `DeviceInfo.locationPermission`, the same on both phones: `{PRECISE,APPROXIMATE}_{ALWAYS,WHILE_IN_USE}` or `DENIED`. */
internal fun locationPermissionLabel(context: Context): String {
    val precision =
        when {
            hasPreciseLocation(context) -> "PRECISE"
            hasApproximateLocation(context) -> "APPROXIMATE"
            else -> return "DENIED"
        }
    val background =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
    return precision + if (background) "_ALWAYS" else "_WHILE_IN_USE"
}

/** True when the system will not put the app to sleep to save battery (what long recordings need). */
internal fun isIgnoringBatteryOptimizations(context: Context): Boolean =
    context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

/** No device identifiers (docs/privacy/data-classification.md) — just what a device-matrix row needs. */
internal fun deviceInfo(context: Context): DeviceInfo {
    val appVersion =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "unknown"
    val power = context.getSystemService(PowerManager::class.java)
    return DeviceInfo(
        model = Build.MODEL,
        osVersion = "Android ${Build.VERSION.RELEASE}",
        appVersion = appVersion,
        manufacturer = Build.MANUFACTURER,
        buildId = BuildConfig.COMMIT_ID,
        locationPermission = locationPermissionLabel(context),
        powerSaverOn = power.isPowerSaveMode,
        batteryOptimisationExempt = power.isIgnoringBatteryOptimizations(context.packageName),
    )
}

/** What the raw file says about where and with what it was recorded (ADR-0041). */
internal fun recordingOrigin(context: Context): RecordingOrigin {
    val device = deviceInfo(context)
    val sensor = (context.applicationContext as? AverynApplication)?.sensorPrefs?.about
    return RecordingOrigin(
        timeZone = TimeZone.getDefault().id,
        deviceModel = "${device.manufacturer} ${device.model}",
        osVersion = device.osVersion,
        appVersion = device.appVersion,
        buildId = device.buildId,
        altitudeDatum = ALTITUDE_WGS84,
        sensorMaker = sensor?.maker,
        sensorModel = sensor?.model,
        sensorFirmware = sensor?.firmware,
    )
}

/**
 * True when a fix can arrive while the app is in the background (a restart by the system): precise location and,
 * from Android 10, "Allow all the time". Without it a resumed recording would count the interruption as recording
 * time while no fix reaches it, so such a restart asks the user instead (S5).
 */
internal fun canRecordInBackground(context: Context): Boolean =
    hasPreciseLocation(context) &&
        (
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        )
