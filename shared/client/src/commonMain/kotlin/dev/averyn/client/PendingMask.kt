package dev.averyn.client

import dev.averyn.tracking.ActivityStore

/** The fields a withdrawal still has to blank in the activity that was being recorded when it was made. */
data class PendingMask(
    val activityId: String,
    val scopes: Set<String>,
)

/**
 * Deletes from the phone what [withdrawn] covers, and does what an earlier withdrawal left waiting once its activity
 * has ended. The band is still writing the activity being recorded ([liveId]), so its frames are blanked later: the
 * result is what still waits, for the caller to keep on disk and pass back.
 */
fun eraseWithdrawnData(
    store: ActivityStore,
    withdrawn: Set<String>,
    liveId: String?,
    pending: PendingMask?,
): PendingMask? {
    var waiting = pending
    if (waiting != null && waiting.activityId != liveId) {
        store.maskSynapse(waiting.activityId, waiting.scopes)
        waiting = null
    }
    if (withdrawn.isNotEmpty() && store.eraseWithdrawn(withdrawn, liveId) && liveId != null) {
        waiting = PendingMask(liveId, waiting?.scopes.orEmpty() + withdrawn)
    }
    return waiting
}
