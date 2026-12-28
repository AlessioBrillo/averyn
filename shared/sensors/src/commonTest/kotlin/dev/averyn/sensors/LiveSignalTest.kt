package dev.averyn.sensors

import kotlin.test.Test
import kotlin.test.assertEquals

class LiveSignalTest {
    /** A raw frame of the PPG: two channels, s16, [values] interleaved. */
    private fun ppg(
        sequence: Int,
        vararg values: Int,
    ): ByteArray {
        val frame = ByteArray(SYNAPSE_RAW_HEADER_BYTES + values.size * 2)
        frame[0] = SYNAPSE_RAW_FRAME_VERSION.toByte()
        frame[1] = SynapseRawStream.PPG.id.toByte()
        frame[2] = sequence.toByte()
        frame[9] = values.size.toByte()
        frame[10] = SynapseRawFormat.S16.code.toByte()
        values.forEachIndexed { i, v ->
            frame[SYNAPSE_RAW_HEADER_BYTES + i * 2] = v.toByte()
            frame[SYNAPSE_RAW_HEADER_BYTES + i * 2 + 1] = (v shr 8).toByte()
        }
        return frame
    }

    @Test
    fun itShowsTheFirstChannelAndBreaksTheLineWhereFramesWereLost() {
        val live = LiveSignal(SynapseRawStream.PPG)
        live.onNotify(ppg(0, 10, 99, 11, 99))
        live.onNotify(ppg(2, 14, 99, 15, 99)) // frame 1 was lost: two samples
        live.onNotify(ppg(2, 14, 99, 15, 99)) // a repeat adds nothing
        live.onNotify(byteArrayOf(1)) // not a frame

        assertEquals(listOf(10, 11, null, null, 14, 15), live.values().takeLast(6))
        assertEquals(50 * LIVE_SECONDS, live.values().size)
        assertEquals(2, live.frames)
    }

    @Test
    fun aLongSilenceEmptiesTheScreenAndNothingMore() {
        val live = LiveSignal(SynapseRawStream.PPG)
        live.onNotify(ppg(0, 10, 99))
        live.onNotify(ppg(60, 20, 99))
        assertEquals(20, live.values().last())
        assertEquals(50 * LIVE_SECONDS, live.values().size)
    }
}
