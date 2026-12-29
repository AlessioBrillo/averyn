package dev.averyn.tracking

import kotlin.math.roundToLong

/** After this long with no new value the barometer is taken to have stopped. */
const val PRESSURE_OLD_MS = 10_000L

/** The reading taken at [atMs] in hPa to the hundredth, or null when there is none or it is old. */
fun freshPressure(
    hpa: Double,
    atMs: Long,
    nowMs: Long,
): Double? = if (atMs > 0 && nowMs - atMs < PRESSURE_OLD_MS) (hpa * 100).roundToLong() / 100.0 else null
