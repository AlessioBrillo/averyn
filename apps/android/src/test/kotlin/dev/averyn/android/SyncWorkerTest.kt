package dev.averyn.android

import androidx.work.ExistingWorkPolicy
import androidx.work.WorkInfo.State
import dev.averyn.sync.SyncRunResult
import kotlin.test.Test
import kotlin.test.assertEquals

class SyncWorkerTest {
    @Test
    fun aRequestDuringAnUploadIsQueuedOnceAndNeverCancelsIt() {
        for (byUser in listOf(true, false)) {
            assertEquals(ExistingWorkPolicy.APPEND_OR_REPLACE, syncPolicy(listOf(State.RUNNING), byUser))
            assertEquals(ExistingWorkPolicy.KEEP, syncPolicy(listOf(State.RUNNING, State.BLOCKED), byUser))
        }
    }

    @Test
    fun onlyTheUserSkipsTheBackoff() {
        assertEquals(ExistingWorkPolicy.KEEP, syncPolicy(listOf(State.ENQUEUED), byUser = false))
        assertEquals(ExistingWorkPolicy.REPLACE, syncPolicy(listOf(State.ENQUEUED), byUser = true))
        assertEquals(ExistingWorkPolicy.REPLACE, syncPolicy(listOf(State.ENQUEUED, State.BLOCKED), byUser = true))
    }

    @Test
    fun retriesOnlyWhatCanStillSucceedWithoutTheUser() {
        assertEquals(true, shouldRetry(SyncRunResult(uploaded = 1, retryable = 1, permanent = 0, needsLogin = false)))
        assertEquals(false, shouldRetry(SyncRunResult(uploaded = 2, retryable = 0, permanent = 0, needsLogin = false)))
        assertEquals(false, shouldRetry(SyncRunResult(uploaded = 0, retryable = 0, permanent = 3, needsLogin = false)))
        // Signed out or token refused: backoff retries would just fail again; signing in enqueues a fresh run.
        assertEquals(false, shouldRetry(SyncRunResult(uploaded = 0, retryable = 1, permanent = 0, needsLogin = true)))
    }
}
