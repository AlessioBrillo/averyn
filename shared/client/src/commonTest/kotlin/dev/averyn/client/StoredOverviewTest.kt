package dev.averyn.client

import dev.averyn.api.PrivacyZone
import dev.averyn.api.PrivacyZones
import kotlin.test.Test
import kotlin.test.assertEquals

class StoredOverviewTest {
    private fun item(
        state: HistorySyncState,
        deletedOnServer: Boolean = false,
        bytes: Long = 100,
        heartRate: Boolean = false,
    ) = DeviceActivityItem(
        activityId = "a$state$bytes",
        sport = "RUN",
        startedAtMs = 0,
        syncState = state,
        deletedOnServer = deletedOnServer,
        localBytes = bytes,
        hasHeartRateSidecar = heartRate,
    )

    @Test
    fun `an empty phone has nothing stored`() {
        assertEquals(
            StoredOverview(0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
            storedOverviewOf(emptyList(), CacheStats(), PrivacyZones(), signedIn = false),
        )
    }

    @Test
    fun `each activity is counted once by where it is`() {
        val overview =
            storedOverviewOf(
                device =
                    listOf(
                        item(HistorySyncState.LOCAL_ONLY, bytes = 1),
                        item(HistorySyncState.QUEUED, bytes = 2),
                        item(HistorySyncState.SYNCED, bytes = 3, heartRate = true),
                        item(HistorySyncState.SYNCED, deletedOnServer = true, bytes = 4),
                        item(HistorySyncState.FAILED_PERMANENT, bytes = 5, heartRate = true),
                    ),
                cache = CacheStats(detailCount = 7, bytes = 900),
                zones = PrivacyZones(listOf(PrivacyZone(45.0, 9.0, 200))),
                signedIn = true,
            )
        assertEquals(5, overview.onPhone)
        assertEquals(2, overview.onlyOnPhone)
        assertEquals(1, overview.waiting)
        assertEquals(1, overview.synced)
        assertEquals(1, overview.trouble)
        assertEquals(15, overview.phoneBytes)
        assertEquals(2, overview.withHeartRate)
        assertEquals(7, overview.serverCopies)
        assertEquals(900, overview.serverCopyBytes)
        assertEquals(1, overview.privacyZones)
    }

    @Test
    fun `without a session nothing waits for an upload`() {
        val device = listOf(item(HistorySyncState.QUEUED), item(HistorySyncState.SYNCED))
        val overview = storedOverviewOf(device, CacheStats(), PrivacyZones(), signedIn = false)
        assertEquals(0, overview.waiting)
        assertEquals(1, overview.onlyOnPhone)
        assertEquals(1, overview.synced)
    }
}
