package dev.averyn.client

/** The shortest stretch a signal can be zoomed to, as on the web. */
private const val MIN_SPAN_MS = 20.0

/** The part of a recorded signal on the screen, in milliseconds since the recording began. */
data class SignalRange(
    val fromMs: Double,
    val toMs: Double,
) {
    /** Closer ([factor] below 1) or farther, around the middle, inside a recording of [totalMs]. */
    fun zoomed(
        factor: Double,
        totalMs: Double,
    ): SignalRange {
        val span = ((toMs - fromMs) * factor).coerceAtLeast(MIN_SPAN_MS).coerceAtMost(totalMs)
        val middle = (fromMs + toMs) / 2
        return SignalRange(middle - span / 2, middle + span / 2).inside(totalMs)
    }

    /** Moved by a [share] of what is on the screen; negative goes back in time. */
    fun moved(
        share: Double,
        totalMs: Double,
    ): SignalRange {
        val shift = (toMs - fromMs) * share
        return SignalRange(fromMs + shift, toMs + shift).inside(totalMs)
    }

    private fun inside(totalMs: Double): SignalRange {
        val span = minOf(toMs - fromMs, totalMs)
        val from = fromMs.coerceIn(0.0, totalMs - span)
        return SignalRange(from, from + span)
    }
}
