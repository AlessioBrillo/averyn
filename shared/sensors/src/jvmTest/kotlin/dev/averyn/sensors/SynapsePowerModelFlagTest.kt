package dev.averyn.sensors

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Contract 2.3, `raw_frame_v1.json` flag bit 1 (`power_is_model`): a POWER frame whose current is the band's tier
 * model, not an INA219 measurement. The 2.2 decoder ignored the bit, so a model would have been shown as a
 * measurement. The device repository's fixtures never set it (their hashes did not change), so the frames are
 * built here, byte by byte, from the header layout of the contract.
 */
class SynapsePowerModelFlagTest {
    private val modelBit = SYNAPSE_RAW_FLAG_POWER_IS_MODEL
    private val wrapBit = SYNAPSE_RAW_FLAG_TS_EPOCH_WRAPPED

    /** One frame: version 1, [stream], [seq], timestamp 1000 us, [flags], [count] values of 32-bit zero, no drops. */
    private fun frame(
        stream: Int,
        seq: Int,
        flags: Int,
        count: Int = 4,
        format: Int = 3,
    ): ByteArray {
        val header =
            byteArrayOf(
                1,
                stream.toByte(),
                (seq and 0xFF).toByte(),
                (seq shr 8).toByte(),
                0xE8.toByte(),
                0x03,
                0,
                0,
                flags.toByte(),
                count.toByte(),
                format.toByte(),
                0,
            )
        return header + ByteArray(count * 4)
    }

    private fun header(bytes: ByteArray): SynapseRawHeader =
        assertIs<SynapseRawResult.Frame>(decodeSynapseRawFrame(bytes)).header

    @Test
    fun aPowerFrameWithBitOneIsAModel() {
        assertTrue(header(frame(stream = 7, seq = 0, flags = modelBit)).powerIsModel)
    }

    @Test
    fun aPowerFrameWithoutTheBitIsAMeasurement() {
        assertFalse(header(frame(stream = 7, seq = 0, flags = 0)).powerIsModel)
    }

    @Test
    fun theTwoFlagBitsAreIndependent() {
        val both = header(frame(stream = 7, seq = 0, flags = wrapBit or modelBit))
        assertTrue(both.powerIsModel)
        assertTrue(both.timestampWrapped)
        val wrapOnly = header(frame(stream = 7, seq = 0, flags = wrapBit))
        assertFalse(wrapOnly.powerIsModel)
        assertTrue(wrapOnly.timestampWrapped)
        val modelOnly = header(frame(stream = 7, seq = 0, flags = modelBit))
        assertFalse(modelOnly.timestampWrapped, "the model bit is not a clock wrap")
    }

    @Test
    fun theBitMeansNothingOnTheOtherStreams() {
        // ECG (stream 1, 16-bit values) with bit 1 set: not a power frame, so not a model.
        assertFalse(header(frame(stream = 1, seq = 0, flags = modelBit, count = 4, format = 2)).powerIsModel)
    }

    @Test
    fun aRecordingCountsItsModelPowerFramesAndOnlyThose() {
        val session = SynapseRawSession()
        val flags = listOf(modelBit, 0, modelBit, modelBit)
        for ((seq, f) in flags.withIndex()) {
            assertIs<SynapseRawOutcome.Accepted>(session.onFrame(frame(stream = 7, seq = seq, flags = f)))
        }
        // An ECG stream next to it, with the same bit set, adds nothing to the power count.
        session.onFrame(frame(stream = 1, seq = 0, flags = modelBit, count = 4, format = 2))

        val power = assertNotNull(session.streams[SynapseRawStream.POWER])
        assertEquals(4, power.frames)
        assertEquals(3, power.modelPowerFrames)
        assertEquals(0, assertNotNull(session.streams[SynapseRawStream.ECG]).modelPowerFrames)
    }

    @Test
    fun aRepeatedFrameIsNotCountedTwice() {
        val session = SynapseRawSession()
        val model = frame(stream = 7, seq = 0, flags = modelBit)
        session.onFrame(model)
        assertIs<SynapseRawOutcome.OutOfOrder>(session.onFrame(model))
        assertEquals(1, assertNotNull(session.streams[SynapseRawStream.POWER]).modelPowerFrames)
    }
}
