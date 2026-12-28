package dev.averyn.sensors

import kotlin.test.Test
import kotlin.test.assertEquals

class SynapseProblemsTest {
    /** A version-2 frame with only the version, the flags and `sensor_health` set. */
    private fun problemsOf(
        flags: Int,
        health: Int,
    ): Set<SynapseProblem> {
        val data = ByteArray(SYNAPSE_FEATURE_FRAME_BYTES)
        data[0] = SYNAPSE_FEATURE_FRAME_VERSION.toByte()
        data[1] = flags.toByte()
        data[25] = health.toByte()
        return (parseSynapseFeatureFrame(data) as SynapseFrameResult.Frame).frame.problems()
    }

    private val boardWhole = SynapseHealth.ECG or SynapseHealth.PPG or SynapseHealth.IMU

    @Test
    fun aWholeBandWithItsElectrodesOnHasNoProblem() {
        // No temperature and no power chip: a band may be built without them.
        assertEquals(emptySet(), problemsOf(flags = 0, health = boardWhole))
    }

    @Test
    fun theFlagsAndTheMissingSensorsAreEachNamed() {
        assertEquals(setOf(SynapseProblem.LEAD_OFF), problemsOf(flags = 0x02, health = boardWhole))
        assertEquals(setOf(SynapseProblem.ECG_SIGNAL_ABSENT), problemsOf(flags = 0x20, health = boardWhole))
        assertEquals(
            setOf(SynapseProblem.ECG_MISSING, SynapseProblem.PPG_MISSING, SynapseProblem.IMU_MISSING),
            problemsOf(flags = 0, health = 0),
        )
    }
}
