package dev.averyn.tracking

import dev.averyn.domain.ActivityState

/**
 * An interruption older than this is not resumed silently: whoever opens the app days later should decide
 * whether those days belong to the activity (TDD-0006 §5.1). Within it, resuming is what a runner who just
 * lost the app to the OS wants.
 */
const val AUTO_RESUME_MAX_GAP_MS = 30L * 60 * 1000

enum class ResumeAction { RESUME_NOW, ASK_USER }

/** The newest interrupted activity and what to do with it. */
data class ResumeDecision(
    val metadata: ActivityMetadata,
    val state: ActivityState,
    /** Wall-clock millis since the last sample or event; negative if the system clock was moved back. */
    val gapMs: Long,
    val action: ResumeAction,
)

/** Wall-clock time since the activity last recorded something, and whether precise location is available. */
internal fun resumeAction(
    gapMs: Long,
    hasPrecisePermission: Boolean,
): ResumeAction =
    if (hasPrecisePermission && gapMs <= AUTO_RESUME_MAX_GAP_MS) ResumeAction.RESUME_NOW else ResumeAction.ASK_USER

/**
 * What to do with the interrupted activity that was active most recently, or null when none is interrupted.
 * One policy for both platforms (TDD-0006 §5.1): a kill during STOPPING is always finalized (no GPS involved);
 * anything else resumes by itself only when recent and [hasPrecisePermission], otherwise the user is asked.
 * Extension functions on [ActivityStore] so Swift reaches them as `store.resumeDecision(...)`.
 */
fun ActivityStore.resumeDecision(
    nowTimeMs: Long,
    hasPrecisePermission: Boolean,
): ResumeDecision? = newestOf(interrupted().map { interruptionOf(it) }, nowTimeMs, hasPrecisePermission)

/** An interrupted activity as its file left it. */
private class Interruption(
    val metadata: ActivityMetadata,
    val state: ActivityState,
    val lastKnownTimeMs: Long,
)

private fun ActivityStore.interruptionOf(metadata: ActivityMetadata): Interruption {
    val replayed = replay(this, metadata.activityId)
    return Interruption(metadata, replayed.lastState, replayed.lastKnownTimeMs)
}

private fun newestOf(
    interruptions: List<Interruption>,
    nowTimeMs: Long,
    hasPrecisePermission: Boolean,
): ResumeDecision? {
    val newest = interruptions.maxByOrNull { it.lastKnownTimeMs } ?: return null
    val gapMs = nowTimeMs - newest.lastKnownTimeMs
    val action =
        if (newest.state == ActivityState.STOPPING) {
            ResumeAction.RESUME_NOW
        } else {
            // An indoor activity does not use the location, so a phone that withholds it can still go on (ADR-0044).
            resumeAction(gapMs, hasPrecisePermission || !newest.metadata.sport.usesLocation)
        }
    return ResumeDecision(newest.metadata, newest.state, gapMs, action)
}

/**
 * Finishes every interrupted activity except [keepId] at its last known time, so none stays orphaned in the
 * store while the app deals with the newest one (each is recovered by its own throwaway recorder; the app's
 * recorder serves one activity at a time). Returns how many were finished: their sync is now due.
 */
fun ActivityStore.finishOlderInterrupted(
    keepId: String?,
    nowElapsedRealtimeMs: Long,
    nowTimeMs: Long,
): Int {
    var finished = 0
    interrupted().filter { it.activityId != keepId }.forEach { metadata ->
        finishInterrupted(metadata.activityId, nowElapsedRealtimeMs, nowTimeMs)
        finished++
    }
    return finished
}

private fun ActivityStore.finishInterrupted(
    activityId: String,
    nowElapsedRealtimeMs: Long,
    nowTimeMs: Long,
) {
    val recorder = ActivityRecorder(this)
    when (recorder.recover(activityId, nowElapsedRealtimeMs, nowTimeMs)) {
        is RecoveryResult.Resumed -> recorder.stop(recorder.lastKnownElapsedRealtimeMs, recorder.lastKnownTimeMs)
        is RecoveryResult.Completed -> {}
    }
}

/**
 * What the launch found (TDD-0006 §5.1): the newest interrupted activity and what to do with it, how many older
 * ones were finished on the way (their sync is due), and [failure] when a stored file could not be read or finished
 * (the others are not held back by it). [failure] is the exception's class name, never its message (a path or a file's
 * content has no place in a log).
 */
class LaunchRecovery(
    val decision: ResumeDecision?,
    val finishedOlder: Int,
    val failure: String?,
)

/**
 * The one launch routine of both phones: decide on the newest interrupted activity and finish the older ones.
 *
 * Reads whole stored files, so call it off the main thread. It never throws: a file that cannot be read (a full
 * or failing disk, a corrupt first line) would otherwise end the process from Swift, where Kotlin exceptions are
 * not catchable. The activity files stay on disk; the failure is reported so the caller can say so.
 */
fun ActivityStore.planLaunchRecovery(
    nowElapsedRealtimeMs: Long,
    nowTimeMs: Long,
    hasPrecisePermission: Boolean,
): LaunchRecovery {
    var failure: String? = null

    fun <T> attempt(block: () -> T): T? =
        try {
            block()
        } catch (e: Exception) {
            failure = e::class.simpleName ?: "Exception"
            null
        }

    // One activity at a time: a file that fails must not hide the run that was going on a minute ago.
    val interruptions =
        attempt { activityIds() }.orEmpty().mapNotNull { id ->
            attempt { if (isInterrupted(id)) metadataOf(id)?.let { interruptionOf(it) } else null }
        }
    val decision = newestOf(interruptions, nowTimeMs, hasPrecisePermission)
    val finished =
        interruptions
            .map { it.metadata.activityId }
            .filter { it != decision?.metadata?.activityId }
            .count { id -> attempt { finishInterrupted(id, nowElapsedRealtimeMs, nowTimeMs) } != null }
    return LaunchRecovery(decision, finished, failure)
}
