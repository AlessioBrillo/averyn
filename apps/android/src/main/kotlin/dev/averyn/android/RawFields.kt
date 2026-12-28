package dev.averyn.android

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.os.SystemClock
import android.util.Log
import androidx.core.location.LocationCompat
import androidx.core.location.altitude.AltitudeConverterCompat
import java.util.concurrent.Executors
import kotlin.math.roundToLong

/** The height of the ellipsoid over the sea changes by a few centimetres in this distance. */
private const val SEPARATION_VALID_M = 1_000f
private const val SEPARATION_RETRY_MS = 30_000L

/** Farther than this the distance between the two surfaces is another one: tens of metres between two countries. */
private const val SEPARATION_USABLE_M = 20_000f

/** A pressure older than this is not the one of the fix (the sensor stopped). */
private const val PRESSURE_OLD_MS = 10_000L

/**
 * The height above the sea of a fix, which Android reports over the WGS84 ellipsoid (ADR-0041).
 *
 * The converter reads its tables from the disk and may not run on the main thread, where the fixes arrive. So it runs
 * aside, once a kilometre, and gives the distance between the two surfaces; the main thread only subtracts it. Until the
 * first answer, or if it fails, a fix has no height above the sea and the recording goes on. So does a fix far from the
 * last answer: the first one after a flight can still be the city left behind, and what is stored is never corrected.
 */
internal class SeaLevel(
    private val context: Context,
) {
    private class Separation(
        val at: Location,
        val meters: Double,
    )

    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "sea-level").apply { isDaemon = true } }

    @Volatile
    private var known: Separation? = null

    @Volatile
    private var busy = false
    private var triedAtMs = -SEPARATION_RETRY_MS

    /** Main thread only. */
    fun heightOf(fix: Location): Double? {
        if (!fix.hasAltitude()) return null
        val current = known
        val awayM = current?.at?.distanceTo(fix)
        if (awayM == null || awayM > SEPARATION_VALID_M) ask(Location(fix))
        return current?.takeIf { separationUsable(awayM) }?.let { heightAboveSea(fix.altitude, it.meters) }
    }

    private fun ask(fix: Location) {
        val nowMs = SystemClock.elapsedRealtime()
        if (busy || nowMs - triedAtMs < SEPARATION_RETRY_MS) return
        busy = true
        triedAtMs = nowMs
        worker.execute {
            try {
                AltitudeConverterCompat.addMslAltitudeToLocation(context, fix)
                if (LocationCompat.hasMslAltitude(fix)) {
                    known = Separation(fix, fix.altitude - LocationCompat.getMslAltitudeMeters(fix))
                }
            } catch (e: Exception) {
                // Never the message: it may hold a position.
                Log.w("Averyn", "no height above the sea: ${e.javaClass.simpleName}")
            } finally {
                busy = false
            }
        }
    }

    fun close() {
        worker.shutdown()
    }
}

/** Whether an answer given [awayM] metres from here is still good enough while the next one is asked for. */
internal fun separationUsable(awayM: Float?): Boolean = awayM != null && awayM <= SEPARATION_USABLE_M

/** To the centimetre: more digits would only be the noise of the subtraction. */
internal fun heightAboveSea(
    ellipsoidM: Double,
    separationM: Double,
): Double? = (ellipsoidM - separationM).takeIf { it.isFinite() }?.let { (it * 100).roundToLong() / 100.0 }

/** The last air pressure of the phone, if it has a barometer. It needs no permission. */
internal class Barometer(
    context: Context,
) : SensorEventListener {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private var listening = false
    private var hpa = 0.0
    private var atMs = 0L

    fun start() {
        if (listening) return
        val sensor = sensors.getDefaultSensor(Sensor.TYPE_PRESSURE) ?: return
        listening = sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL)
    }

    fun stop() {
        if (!listening) return
        sensors.unregisterListener(this)
        listening = false
        atMs = 0
    }

    fun current(): Double? = freshPressure(hpa, atMs, SystemClock.elapsedRealtime())

    override fun onSensorChanged(event: SensorEvent) {
        hpa = event.values[0].toDouble()
        atMs = SystemClock.elapsedRealtime()
    }

    override fun onAccuracyChanged(
        sensor: Sensor?,
        accuracy: Int,
    ) = Unit
}

internal fun freshPressure(
    hpa: Double,
    atMs: Long,
    nowMs: Long,
): Double? = if (atMs > 0 && nowMs - atMs < PRESSURE_OLD_MS) (hpa * 100).roundToLong() / 100.0 else null
