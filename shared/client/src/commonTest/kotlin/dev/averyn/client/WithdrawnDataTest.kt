package dev.averyn.client

import dev.averyn.domain.Sport
import dev.averyn.sensors.encodeSynapseSidecarRecord
import dev.averyn.tracking.ActivityMetadata
import dev.averyn.tracking.ActivityStore
import dev.averyn.tracking.SynapseSidecarKind
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WithdrawnDataTest {
    private val dir = createTestDir("averyn-withdrawn")
    private val store = ActivityStore(dir)

    @AfterTest
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun band(id: String) {
        store.appendSynapse(id, SynapseSidecarKind.RAW, byteArrayOf(1))
        // A file the store counts as an activity, so that the withdrawal walks over it.
        store.create(ActivityMetadata(id, Sport.RUN, 0))
    }

    @Test
    fun whatTheScopeCoversIsDeletedEverywhere() {
        band("a")

        val waiting = eraseWithdrawnData(store, setOf("raw_signals"), liveId = null, pending = null)

        assertNull(waiting)
        assertFalse(store.hasSynapse("a", SynapseSidecarKind.RAW))
    }

    @Test
    fun theFieldsOfTheLiveActivityWaitForItsEnd() {
        band("live")
        val record = encodeSynapseSidecarRecord(1, byteArrayOf(2))
        store.appendSynapse("live", SynapseSidecarKind.FEATURES, record)

        val waiting = eraseWithdrawnData(store, setOf("rr_recording"), liveId = "live", pending = null)
        assertEquals(PendingMask("live", setOf("rr_recording")), waiting)
        assertTrue(store.hasSynapse("live", SynapseSidecarKind.FEATURES))

        assertEquals(waiting, eraseWithdrawnData(store, emptySet(), liveId = "live", pending = waiting))
        assertNull(eraseWithdrawnData(store, emptySet(), liveId = null, pending = waiting))
    }
}
