package dev.averyn.analysis

import kotlin.math.abs
import kotlin.math.sqrt

/** Version of the heart-rate variability (docs/metrics/hrv.md, ADR-0045). */
const val HRV_ALGORITHM_VERSION = "hrv-v1"

/** The length of one window: the shortest that is comparable with the literature. */
const val HRV_WINDOW_MS = 300_000L

/** Under this share of a window with signal, the window has no value. */
private const val MIN_COVERAGE = 0.9
private const val MIN_RR_MS = 250.0
private const val MAX_RR_MS = 2_500.0

/** An interval this far from the median of the window is an extra beat or a missed one. */
private const val MEDIAN_TOLERANCE = 0.30
private const val MIN_CLEAN_SHARE = 0.80

/** The spread of the acceleration, in mg, over which the person was not at rest. */
private const val MAX_MOTION_MG = 60.0

/** Why a window has no value. A window is never filled in. */
enum class HrvGap { TOO_LITTLE_SIGNAL, MOTION, IRREGULAR }

data class HrvWindow(
    val startMs: Long,
    val endMs: Long,
    val rmssdMs: Double?,
    val sdnnMs: Double?,
    /** Null when there is a value. */
    val gap: HrvGap?,
)

/** An unbroken stretch of beats, as milliseconds since the recording began: no interval is counted between two of them. */
class BeatStretch(
    val fromMs: Double,
    val toMs: Double,
    val beatsMs: DoubleArray,
)

/** RMSSD and SDNN of some beats; null when they are too few or too irregular to say. */
data class HrvValues(
    val rmssdMs: Double,
    val sdnnMs: Double,
)

/**
 * The variability of the beats of [stretches], of one window. An interval counts when a heart can do it and it is within
 * 30 % of the median; with under 80 % of them there is no value. RMSSD takes only two good intervals in a row.
 */
fun hrvOf(stretches: List<DoubleArray>): HrvValues? {
    val series = stretches.map { beats -> DoubleArray((beats.size - 1).coerceAtLeast(0)) { beats[it + 1] - beats[it] } }
    val all = series.flatMap { it.toList() }
    val possible = all.filter { it in MIN_RR_MS..MAX_RR_MS }
    if (possible.isEmpty()) return null
    val middle = median(possible.toDoubleArray())

    fun good(rr: Double) = rr in MIN_RR_MS..MAX_RR_MS && abs(rr - middle) <= MEDIAN_TOLERANCE * middle
    val kept = all.filter(::good)
    if (kept.size < 2 || kept.size < MIN_CLEAN_SHARE * all.size) return null
    val steps =
        series.flatMap { rr ->
            (1 until rr.size).filter { good(rr[it - 1]) && good(rr[it]) }.map { rr[it] - rr[it - 1] }
        }
    if (steps.isEmpty()) return null
    val mean = kept.average()
    return HrvValues(
        rmssdMs = sqrt(steps.sumOf { it * it } / steps.size),
        sdnnMs = sqrt(kept.sumOf { (it - mean) * (it - mean) } / (kept.size - 1)),
    )
}

/**
 * The windows of a recording of [durationMs]. [motionMg] gives the spread of the acceleration between two instants, null
 * when nothing measured it. The last window is dropped when it is not whole.
 */
fun hrvWindows(
    stretches: List<BeatStretch>,
    durationMs: Long,
    windowMs: Long = HRV_WINDOW_MS,
    motionMg: (Long, Long) -> Double? = { _, _ -> null },
): List<HrvWindow> =
    (0 until durationMs / windowMs).map { w ->
        val from = w * windowMs
        val to = from + windowMs
        val covered =
            stretches.sumOf {
                (
                    minOf(
                        it.toMs,
                        to.toDouble(),
                    ) - maxOf(it.fromMs, from.toDouble())
                ).coerceAtLeast(0.0)
            }
        val values = hrvOf(stretches.map { s -> s.beatsMs.filter { it >= from && it < to }.toDoubleArray() })
        val gap =
            when {
                covered < MIN_COVERAGE * windowMs -> HrvGap.TOO_LITTLE_SIGNAL
                (motionMg(from, to) ?: 0.0) > MAX_MOTION_MG -> HrvGap.MOTION
                values == null -> HrvGap.IRREGULAR
                else -> null
            }
        HrvWindow(from, to, values?.rmssdMs?.takeIf { gap == null }, values?.sdnnMs?.takeIf { gap == null }, gap)
    }

/**
 * The beats a strap or a band sends as intervals, each with the moment it was received. The notifications arrive in
 * bursts, so the beats are placed by adding the intervals up; a silence longer than the intervals explain is a hole.
 */
fun beatsOfIntervals(intervals: List<Pair<Long, Int>>): List<BeatStretch> {
    val stretches = mutableListOf<BeatStretch>()
    var beats = mutableListOf<Double>()

    fun close() {
        if (beats.size > 1) stretches += BeatStretch(beats.first(), beats.last(), beats.toDoubleArray())
        beats = mutableListOf()
    }
    for ((receivedMs, rr) in intervals) {
        val last = beats.lastOrNull()
        if (last == null || abs(receivedMs - (last + rr)) > INTERVAL_DRIFT_MS) {
            close()
            beats += (receivedMs - rr).toDouble()
        }
        beats += beats.last() + rr
    }
    close()
    return stretches
}

/** How far the sum of the intervals may be from the clock of the phone before a beat was lost. */
private const val INTERVAL_DRIFT_MS = 3_000.0
