package dev.averyn.android

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.averyn.sync.ActivitySync
import dev.averyn.sync.SyncRunResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

private const val SYNC_WORK_NAME = "activity-sync"
private const val BY_USER = "by_user"

/**
 * What to do with a new request, given the [states] of the runs that exist. A run reads the list of activities once,
 * when it starts: a request made while it is RUNNING is queued after it (never dropped, never a cancelled upload),
 * and one more behind a run already queued (BLOCKED) adds nothing. A run that has not started yet will see everything,
 * so it is kept, unless the user asked ([byUser]): then it is replaced, which skips the wait of the backoff.
 */
internal fun syncPolicy(
    states: List<WorkInfo.State>,
    byUser: Boolean,
): ExistingWorkPolicy =
    when {
        WorkInfo.State.RUNNING in states ->
            if (WorkInfo.State.BLOCKED in states) ExistingWorkPolicy.KEEP else ExistingWorkPolicy.APPEND_OR_REPLACE
        byUser -> ExistingWorkPolicy.REPLACE
        else -> ExistingWorkPolicy.KEEP
    }

private val enqueueScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/**
 * Asks WorkManager to upload finished activities when the network allows (TDD-0002 §5.7). Safe to call often and from
 * any thread: see [syncPolicy]. The upload endpoint is idempotent, and a run with nothing left to do is cheap.
 */
fun enqueueSync(
    context: Context,
    byUser: Boolean = false,
) {
    val request =
        OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(workDataOf(BY_USER to byUser))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
    val work = WorkManager.getInstance(context)
    enqueueScope.launch {
        val states = work.getWorkInfosForUniqueWorkFlow(SYNC_WORK_NAME).first().map { it.state }
        work.enqueueUniqueWork(SYNC_WORK_NAME, syncPolicy(states, byUser), request)
    }
}

/** The session ended: what waits or runs is not of the next one. */
fun cancelSync(context: Context) {
    WorkManager.getInstance(context).cancelUniqueWork(SYNC_WORK_NAME)
}

/** Try again later (with backoff) only if something can still succeed without the user: not when sign-in is needed. */
internal fun shouldRetry(result: SyncRunResult): Boolean = result.retryable > 0 && !result.needsLogin

class SyncWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as AverynApplication
        val serverUrl = app.auth.serverUrl ?: return Result.success() // no server configured: nothing to do
        val token =
            try {
                app.auth.freshAccessToken()
            } catch (e: CancellationException) {
                throw e // WorkManager cancelled this worker: don't report it as retryable
            } catch (e: Exception) {
                return Result.retry() // no network or the IdP is unreachable
            }
        if (!app.syncAllowed()) return Result.success() // another account: the user's answer starts it again
        val sync = ActivitySync.create(app.store, serverUrl)
        sync.consentScopes = app.consents.uploadable
        sync.retryRefused = inputData.getBoolean(BY_USER, false)
        // The raw band signals are big: on mobile data only if the user said so (ADR-0030).
        sync.rawUploads = app.sensorPrefs.rawOnMobile || !isNetworkMetered(applicationContext)
        try {
            return if (shouldRetry(sync.syncPending(token))) Result.retry() else Result.success()
        } finally {
            sync.close()
        }
    }
}

/** Whether the active network costs the user data. Unknown counts as metered: the big upload waits. */
internal fun isNetworkMetered(context: android.content.Context): Boolean =
    runCatching {
        (context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager)
            .isActiveNetworkMetered
    }.getOrDefault(true)
