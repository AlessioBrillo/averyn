package dev.averyn.client

import dev.averyn.api.PrivacyZones

/**
 * The counts of the "what is stored" page (TDD-0015 U8): what is on this phone, what the server also has, how much
 * of the server is copied here. Only numbers: no coordinate, no name, no title.
 */
data class StoredOverview(
    /** Every activity with a file on this phone. */
    val onPhone: Int,
    /** Those the server does not have (no account, not uploaded yet, or deleted there): the phone's file is all there is. */
    val onlyOnPhone: Int,
    /** Those waiting for an upload attempt; none without a session. */
    val waiting: Int,
    /** Those the server has. */
    val synced: Int,
    /** Those whose upload failed. */
    val trouble: Int,
    /** The size of the files of the activities on the phone, in bytes. */
    val phoneBytes: Long,
    /** Activities with a heart-rate sidecar next to them (health data, TDD-0015 U8, ADR-0013). */
    val withHeartRate: Int,
    /** Activities of the server whose detail is copied on this phone (it ends with the session, ADR-0025). */
    val serverCopies: Int,
    val serverCopyBytes: Long,
    val privacyZones: Int,
)

/** The counts of the page, from what the repository already reads ([HistoryRepository.deviceData], `cacheStats`). */
fun storedOverviewOf(
    device: List<DeviceActivityItem>,
    cache: CacheStats,
    zones: PrivacyZones,
    signedIn: Boolean,
): StoredOverview {
    val places = device.map { if (it.deletedOnServer) SummaryPlace.ONLY_ON_PHONE else it.syncState.toPlace(signedIn) }
    return StoredOverview(
        onPhone = device.size,
        onlyOnPhone = places.count { it == SummaryPlace.ONLY_ON_PHONE },
        waiting = places.count { it == SummaryPlace.WAITING },
        synced = places.count { it == SummaryPlace.SYNCED },
        trouble = places.count { it == SummaryPlace.TROUBLE },
        phoneBytes = device.sumOf { it.localBytes },
        withHeartRate = device.count { it.hasHeartRateSidecar },
        serverCopies = cache.detailCount,
        serverCopyBytes = cache.bytes,
        privacyZones = zones.zones.size,
    )
}
