package dev.averyn.analysis

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.tan

/** A beat steeper than this many times the average slope around it. */
private const val GRADIENT_FACTOR = 1.5
private const val SMOOTH_S = 0.1
private const val AVERAGE_S = 0.75

/** A stretch of slope shorter than this share of the usual one is not a beat. */
private const val MIN_LENGTH_FACTOR = 0.4

/** Two beats closer than this are one (200 bpm). */
private const val MIN_DELAY_S = 0.3

private const val NOISE_LOWPASS_HZ = 30.0
private const val NOISE_SHARE = 0.04
private const val NOISE_BEAT_RATIO = 1.01

/**
 * The beats of one unbroken stretch of ECG, as positions in samples, placed between two samples where the peak allows
 * it (docs/metrics/hrv.md). The gradient method published with NeuroKit2, written again, with the rule the device
 * repository adds for a noisy recording: the signal under 30 Hz is used only when there is noise and it shows more
 * beats, because filtering a clean one misplaces some of them.
 */
fun rPeaks(
    ecg: DoubleArray,
    rateHz: Int,
): DoubleArray {
    if (ecg.size < rateHz) return DoubleArray(0) // under a second there is nothing to compare a slope with
    val peaks = gradientPeaks(ecg, rateHz)
    val chosen =
        if (rateHz <= 2 * NOISE_LOWPASS_HZ) {
            peaks
        } else {
            val smooth = lowPass(ecg, rateHz)
            val noise = 1.4826 * median(DoubleArray(ecg.size) { abs(ecg[it] - smooth[it]) })
            val middle = median(smooth)
            val filtered = gradientPeaks(smooth, rateHz)
            val height =
                if (filtered.isEmpty()) {
                    0.0
                } else {
                    median(
                        filtered.map { abs(smooth[it] - middle) }.toDoubleArray(),
                    )
                }
            if (filtered.size > NOISE_BEAT_RATIO * peaks.size && noise > NOISE_SHARE * height) filtered else peaks
        }
    return DoubleArray(chosen.size) { refine(ecg, chosen[it]) }
}

private fun gradientPeaks(
    signal: DoubleArray,
    rateHz: Int,
): List<Int> {
    val n = signal.size
    val slope =
        DoubleArray(n) {
            abs(
                when (it) {
                    0 -> signal[1] - signal[0]
                    n - 1 -> signal[n - 1] - signal[n - 2]
                    else -> (signal[it + 1] - signal[it - 1]) / 2
                },
            )
        }
    val smooth = boxcar(slope, (SMOOTH_S * rateHz).roundToInt())
    val average = boxcar(smooth, (AVERAGE_S * rateHz).roundToInt())
    val steep = BooleanArray(n) { smooth[it] > GRADIENT_FACTOR * average[it] }
    val stretches = mutableListOf<IntRange>()
    var begin = -1
    for (i in 1 until n) {
        if (steep[i] && !steep[i - 1]) begin = i - 1
        if (!steep[i] && steep[i - 1] && begin >= 0) {
            stretches += begin until i - 1
            begin = -1
        }
    }
    if (stretches.isEmpty()) return emptyList()
    val minLength = stretches.sumOf { it.last - it.first + 1 }.toDouble() / stretches.size * MIN_LENGTH_FACTOR
    val minDelay = (MIN_DELAY_S * rateHz).roundToInt()
    val peaks = mutableListOf<Int>()
    for (stretch in stretches) {
        if (stretch.last - stretch.first + 1 < minLength) continue
        val peak = mostProminent(signal, stretch.first, stretch.last) ?: continue
        if (peak - (peaks.lastOrNull() ?: 0) > minDelay) peaks += peak
    }
    return peaks
}

/** The local maximum of the stretch that rises most over the higher of the valleys next to it; null when it has none. */
private fun mostProminent(
    x: DoubleArray,
    from: Int,
    to: Int,
): Int? {
    var best: Int? = null
    var bestRise = -1.0
    var i = from + 1
    while (i < to) {
        var end = i
        while (end < to && x[end + 1] == x[i]) end++ // a flat top is one maximum, in its middle
        if (x[i] > x[i - 1] && end < to && x[end + 1] < x[i]) {
            var left = x[i]
            var k = i
            while (k >= from && x[k] <= x[i]) left = minOf(left, x[k--])
            var right = x[i]
            k = end
            while (k <= to && x[k] <= x[i]) right = minOf(right, x[k++])
            val rise = x[i] - maxOf(left, right)
            if (rise > bestRise) {
                bestRise = rise
                best = (i + end) / 2
            }
        }
        i = end + 1
    }
    return best
}

/** The top of the parabola through the peak and its neighbours: whole samples alone add milliseconds to every beat. */
private fun refine(
    x: DoubleArray,
    peak: Int,
): Double {
    if (peak <= 0 || peak >= x.size - 1) return peak.toDouble()
    val (a, b, c) = Triple(x[peak - 1], x[peak], x[peak + 1])
    val curve = a - 2 * b + c
    if (b < a || b < c || curve >= 0) return peak.toDouble()
    return peak + (0.5 * (a - c) / curve).coerceIn(-0.5, 0.5)
}

/** A moving average of [width] samples, the ends held at their value. */
private fun boxcar(
    x: DoubleArray,
    width: Int,
): DoubleArray {
    if (width <= 1) return x.copyOf()
    val before = width / 2
    var sum = 0.0

    fun at(i: Int) = x[i.coerceIn(0, x.size - 1)]
    for (k in -before until width - before) sum += at(k)
    return DoubleArray(x.size) { i ->
        val mean = sum / width
        sum += at(i + width - before) - at(i - before)
        mean
    }
}

/** Second-order Butterworth under 30 Hz, forwards and backwards, so that no beat is moved. */
private fun lowPass(
    x: DoubleArray,
    rateHz: Int,
): DoubleArray {
    val k = tan(PI * NOISE_LOWPASS_HZ / rateHz)
    val norm = 1 / (1 + sqrt(2.0) * k + k * k)
    val b0 = k * k * norm
    val a1 = 2 * (k * k - 1) * norm
    val a2 = (1 - sqrt(2.0) * k + k * k) * norm

    fun pass(input: DoubleArray): DoubleArray {
        // Started as if the first value had always been there: no jump at the edge.
        var x1 = input[0]
        var x2 = input[0]
        var y1 = input[0]
        var y2 = input[0]
        return DoubleArray(input.size) {
            val y = b0 * (input[it] + 2 * x1 + x2) - a1 * y1 - a2 * y2
            x2 = x1
            x1 = input[it]
            y2 = y1
            y1 = y
            y
        }
    }
    return pass(pass(x).reversedArray()).reversedArray()
}

internal fun median(values: DoubleArray): Double {
    if (values.isEmpty()) return 0.0
    val sorted = values.sortedArray()
    val half = sorted.size / 2
    return if (sorted.size % 2 == 1) sorted[half] else (sorted[half - 1] + sorted[half]) / 2
}
