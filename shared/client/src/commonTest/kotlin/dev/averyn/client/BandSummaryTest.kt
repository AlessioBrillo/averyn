package dev.averyn.client

import dev.averyn.sensors.SYNAPSE_FEATURE_FRAME_BYTES
import dev.averyn.sensors.encodeSynapseSidecarRecord
import dev.averyn.tracking.ActivityStore
import dev.averyn.tracking.SynapseSidecarKind
import kotlinx.io.files.Path
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class BandSummaryTest {
    private lateinit var dir: Path
    private lateinit var store: ActivityStore
    private val granted = setOf("signal_quality", "hrv_analysis")

    @BeforeTest
    fun setUp() {
        dir = createTestDir("averyn-band-test")
        store = ActivityStore(dir)
    }

    @AfterTest
    fun tearDown() {
        dir.deleteRecursively()
    }

    /** A version-2 feature frame: quality 127/254, battery as given, RMSSD 40. */
    private fun frame(
        second: Int,
        battery: Int,
    ) = encodeSynapseSidecarRecord(
        second * 1_000_000_000L,
        ByteArray(SYNAPSE_FEATURE_FRAME_BYTES).also {
            it[0] = 2
            it[2] = second.toByte()
            it[4] = (second and 0xFF).toByte() // the clock of the band only has to grow
            it[13] = 127
            it[17] = battery.toByte()
            it[20] = 40
        },
    )

    @Test
    fun theSummaryComesFromTheFilesOfThePhoneUnderItsConsents() {
        for (second in listOf(0, 1, 2, 4)) { // 3 was lost on the link
            store.appendSynapse("a1", SynapseSidecarKind.FEATURES, frame(second, battery = 90 - second))
        }
        val summary = assertNotNull(bandSummaryOf(store, "a1", granted))
        val features = assertNotNull(summary.features)
        assertEquals(listOf<Int?>(40, 40, 40, 40), features.rmssdMs)
        assertNull(summary.raw)
        assertEquals(
            BandNumbers(
                0.5,
                coveredPercent = 80,
                batteryStart = 90,
                batteryEnd = 86,
                lostFrames = 1,
                interruptions = 0,
            ),
            bandNumbersOf(summary, recordingMs = 5_000),
        )

        val masked = bandSummaryOf(store, "a1", setOf("signal_quality"))
        assertEquals(listOf<Int?>(null, null, null, null), masked?.features?.rmssdMs)
        assertNull(bandSummaryOf(store, "a1", emptySet()))
        assertNull(bandSummaryOf(store, "never", granted))
    }
}
