package dev.averyn.sensors

/** How much of a signal the live view shows. */
const val LIVE_SECONDS = 5

/**
 * The last [LIVE_SECONDS] of one raw stream while the band is worn and its screen is open: nothing is stored. Fed with
 * the notifications in the order they arrive; not thread-safe, one thread feeds and reads it.
 *
 * A hole is as long as the frames that were lost, so the line breaks where the signal was not received. Values are the
 * wire's integers of the first channel: the shape is what matters here, and the electrodes are what is being checked.
 */
class LiveSignal(
    val stream: SynapseRawStream,
) {
    private val info = SYNAPSE_STREAMS.getValue(stream)
    private val tracker = SynapseSequenceTracker()
    private val ring = arrayOfNulls<Int>(info.rateHz * LIVE_SECONDS)
    private var next = 0

    /** Frames received since the screen opened: zero means the band is silent on this stream. */
    var frames = 0
        private set

    fun onNotify(data: ByteArray) {
        val raw = decodeSynapseRawFrame(data) as? SynapseRawResult.Frame ?: return
        if (raw.header.stream != stream) return
        val samples = raw.values.size / info.channels
        when (val verdict = tracker.classify(raw.header.sequence, raw.header.linkStart, clockFell = false)) {
            SynapseSequenceVerdict.OutOfOrder -> return
            is SynapseSequenceVerdict.InOrder -> repeat(minOf(verdict.missed * samples, ring.size)) { add(null) }
            else -> add(null) // a new link or a new start of the band: not the same line
        }
        frames++
        for (i in 0 until samples) add(raw.values[i * info.channels])
    }

    private fun add(value: Int?) {
        ring[next] = value
        next = (next + 1) % ring.size
    }

    /** Oldest first; null where there is nothing to draw. */
    fun values(): List<Int?> = List(ring.size) { ring[(next + it) % ring.size] }
}
