package dev.averyn.tracking

import dev.averyn.metrics.ActivitySnapshot
import kotlin.math.roundToInt

/** One boundary of the distance (a kilometre or a mile) crossed while recording: what a voice cue says (S44). */
data class SplitCue(
    /** 1 for the first kilometre (or mile), 2 for the second... */
    val index: Int,
    /** The moving time of the whole activity at the boundary. */
    val totalMovingMs: Long,
    /** The moving time of this split alone. */
    val splitMovingMs: Long,
    /** The length of the split in metres (1000 or 1609.344): the unit the cue was measured in. */
    val unitM: Double,
    /** The average heart rate of the split; null with no strap. */
    val avgHrBpm: Int? = null,
)

/**
 * The per-kilometre (or per-mile) events of the voice cues. The apps feed it the live [ActivitySnapshot] and speak
 * what it returns; the text-to-speech is theirs, the arithmetic is here, so both phones say the same thing.
 *
 * The distance can jump over a boundary between two updates (a gap in the signal), and then over several: one cue
 * is returned for each, in order, with the time of the crossing interpolated between the two snapshots. A distance
 * that goes back (it never should) crosses nothing. Starting at [startDistanceM] makes a recovered activity not
 * repeat the boundaries it already passed.
 *
 * [unitM] is 1000 for kilometres and 1609.344 for miles, from the profile of the user.
 */
class SplitCueTracker(
    private val unitM: Double,
    startDistanceM: Double = 0.0,
    startMovingMs: Long = 0,
    /**
     * The moving time of the activity at the last boundary passed before the recovery (from the splits of the
     * replayed activity). Without it the first split after a recovery would count only from [startMovingMs], not
     * the whole kilometre. Defaults to [startMovingMs] for a start from zero.
     */
    lastBoundaryMovingMs: Long = startMovingMs,
) {
    init {
        require(unitM > 0) { "unitM must be positive: $unitM" }
    }

    private var lastDistanceM = startDistanceM
    private var lastMovingMs = startMovingMs
    private var nextIndex = (startDistanceM / unitM).toInt() + 1
    private var lastCueMovingMs = lastBoundaryMovingMs

    fun onSnapshot(snapshot: ActivitySnapshot): List<SplitCue> {
        val distanceM = snapshot.distanceM
        val movingMs = snapshot.movingMs
        if (distanceM <= lastDistanceM) {
            lastMovingMs = maxOf(lastMovingMs, movingMs)
            return emptyList()
        }
        val cues = mutableListOf<SplitCue>()
        while (nextIndex * unitM <= distanceM) {
            val boundaryM = nextIndex * unitM
            val share = (boundaryM - lastDistanceM) / (distanceM - lastDistanceM)
            val crossingMs = lastMovingMs + ((movingMs - lastMovingMs) * share).toLong()
            cues += SplitCue(nextIndex, crossingMs, crossingMs - lastCueMovingMs, unitM)
            lastCueMovingMs = crossingMs
            nextIndex++
        }
        lastDistanceM = distanceM
        lastMovingMs = movingMs
        return cues
    }
}

/**
 * The splits of the activity being recorded, with their heart rate: what the recording screen shows and the voice says.
 * Fed in the same order by the live path and by the replay of a recovery, so an activity that was killed carries on
 * with the same splits.
 */
internal class LiveSplits(
    unitM: Double,
) {
    private val tracker = SplitCueTracker(unitM)
    private var bpmSum = 0L
    private var bpmCount = 0

    var last: SplitCue? = null
        private set

    fun onHeartRate(bpm: Int) {
        if (bpm <= 0) return // no reading, not a measured zero
        bpmSum += bpm
        bpmCount++
    }

    /** The splits that ended now. The heart rate goes to the first: a gap that jumps over several has only one. */
    fun onSnapshot(snapshot: ActivitySnapshot): List<SplitCue> {
        val average = if (bpmCount > 0) (bpmSum.toDouble() / bpmCount).roundToInt() else null
        val cues =
            tracker.onSnapshot(snapshot).mapIndexed { index, cue ->
                if (index == 0) cue.copy(avgHrBpm = average) else cue
            }
        if (cues.isNotEmpty()) {
            last = cues.last()
            bpmSum = 0
            bpmCount = 0
        }
        return cues
    }
}
