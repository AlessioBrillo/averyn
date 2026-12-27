package dev.averyn.metrics

import dev.averyn.domain.LocationSample
import kotlin.math.max

private const val POOR_ACCURACY_M = 30.0
private const val IMPOSSIBLE_SPEED_MPS = 50.0
private const val MIN_STEP_M = 5.0
private const val MAX_SPEED_LEG_MS = 10_000L
private const val GOOD_SPEED_ACCURACY_MPS = 1.0

/**
 * What `distance-v2` could be, computed next to `distance-v1` and never shown (docs/metrics/distance.md). The runs of
 * S59 say which one is right; until then the thresholds here are candidates too, not decisions.
 *
 * Fed like [ActivityMetrics]: the accepted samples in order, and [onBreak] where a pause ends the track.
 */
class DistanceCandidates {
    private var last: LocationSample? = null
    private var anchor: LocationSample? = null

    /** `distance-v1` without the fixes of poor accuracy and the ones nobody can reach in the time. */
    var cleanM = 0.0
        private set

    /** Clean, and a step counts only when it is longer than the error of the fix: standing still adds nothing. */
    var gatedM = 0.0
        private set

    /** The speed the receiver measures (from the Doppler shift, not from the positions) over the time. */
    var speedM = 0.0
        private set

    /** The speed where the receiver trusts it, the clean step elsewhere. */
    var mixedM = 0.0
        private set

    fun onBreak() {
        last = null
        anchor = null
    }

    fun onSample(sample: LocationSample) {
        val accuracyM = sample.horizontalAccuracyM ?: 0.0
        if (accuracyM > POOR_ACCURACY_M) return
        val previous = last
        val from = anchor
        if (previous == null || from == null) {
            last = sample
            anchor = sample
            return
        }
        val legMs = sample.elapsedRealtimeMs - previous.elapsedRealtimeMs
        val legM = metersBetween(previous, sample)
        if (legMs <= 0 || legM / (legMs / 1000.0) > IMPOSSIBLE_SPEED_MPS) return
        last = sample
        cleanM += legM
        val stepM = metersBetween(from, sample)
        if (stepM >= max(MIN_STEP_M, accuracyM)) {
            gatedM += stepM
            anchor = sample
        }
        val bySpeedM = speedLeg(previous, sample, legMs)
        speedM += bySpeedM ?: legM
        mixedM += bySpeedM?.takeIf { trusted(previous) && trusted(sample) } ?: legM
    }

    /** Null when a speed is missing or the hole is too long to say it was the speed all along. */
    private fun speedLeg(
        a: LocationSample,
        b: LocationSample,
        legMs: Long,
    ): Double? {
        val from = a.speedMps ?: return null
        val to = b.speedMps ?: return null
        val meters = (from + to) / 2 * legMs / 1000.0
        return meters.takeIf { it.isFinite() && legMs <= MAX_SPEED_LEG_MS }
    }

    private fun trusted(sample: LocationSample) =
        (sample.speedAccuracyMps ?: Double.MAX_VALUE) <= GOOD_SPEED_ACCURACY_MPS

    private fun metersBetween(
        a: LocationSample,
        b: LocationSample,
    ) = haversineMeters(a.latitude, a.longitude, b.latitude, b.longitude)
}
