package dev.averyn.sync

import dev.averyn.domain.ActivityState
import dev.averyn.tracking.ActivityStore
import dev.averyn.tracking.SynapseSidecarKind
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlinx.io.writeString
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** Where an activity is on its way to the server (TDD-0002 §5.3). */
enum class SyncState {
    /** Not finished yet: nothing to upload. */
    LOCAL_ONLY,

    /** Finished and waiting for an upload attempt. */
    QUEUED,
    UPLOADING,
    READY,

    /** Network, server or authentication trouble: trying again later can work. */
    FAILED_RETRYABLE,

    /** The server rejected the file (409 / 413 / 422 / other 4xx): retrying the same bytes cannot work. */
    FAILED_PERMANENT,

    /** The user chose to keep it on this phone when they signed in to another account: uploaded only if they ask. */
    KEPT_LOCAL,
}

@Serializable
data class SyncStatus(
    val state: SyncState,
    val attempts: Int = 0,
    /** Last failure: `AUTH`, `NETWORK` or `HTTP_<code>`; null if there was none. */
    val lastError: String? = null,
    /** The server's id for the activity, once uploaded. */
    val serverActivityId: String? = null,
    /**
     * Of a sidecar recorded under another account (see [SyncStatusStore.startOver]): it goes up only once this account
     * gives the consent, and a refusal does not delete the only copy.
     */
    val inherited: Boolean = false,
)

/**
 * Persists one [SyncStatus] per activity as `<activityId>.sync.json` next to the activity's `.jsonl`; the
 * ADR-0015 store itself is never touched. Written to a temp file and renamed, so a kill leaves the old status.
 *
 * The statuses are about one account of one server. When another one signs in, the app asks the user and then calls
 * [startOver] or [keepAll] before the next upload (TDD-0002 §5.3).
 */
class SyncStatusStore(
    private val store: ActivityStore,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val directory: Path = store.directory

    private fun pathFor(activityId: String) = Path(directory, "$activityId.sync.json")

    /** Null if there is none, or it is unreadable: the caller then simply re-uploads, which is idempotent. */
    fun read(activityId: String): SyncStatus? {
        val path = pathFor(activityId)
        if (!SystemFileSystem.exists(path)) return null
        return try {
            json.decodeFromString(
                SyncStatus.serializer(),
                SystemFileSystem.source(path).buffered().use { it.readString() },
            )
        } catch (e: SerializationException) {
            null
        }
    }

    /**
     * What to show for [activityId]: the stored status, with unfinished and interrupted uploads made explicit.
     * Cheap (no network): the apps call it to render the sync state.
     */
    fun statusOf(activityId: String): SyncStatus {
        val stored = read(activityId)
        if (stored != null && stored.state != SyncState.UPLOADING) return stored
        // UPLOADING on disk with no upload running means the app died mid-upload: it is queued again.
        val state = if (isFinished(activityId)) SyncState.QUEUED else SyncState.LOCAL_ONLY
        return SyncStatus(state, attempts = stored?.attempts ?: 0, lastError = stored?.lastError)
    }

    internal fun isFinished(activityId: String): Boolean {
        val last = store.lastStateOf(activityId)
        return last == ActivityState.COMPLETED || (last == ActivityState.FAILED && !store.isEmptyFailure(activityId))
    }

    fun write(
        activityId: String,
        status: SyncStatus,
    ) {
        val target = pathFor(activityId)
        val temp = Path(directory, "$activityId.sync.json.tmp")
        SystemFileSystem.sink(temp, append = false).buffered().use {
            it.writeString(json.encodeToString(SyncStatus.serializer(), status))
        }
        SystemFileSystem.atomicMove(temp, target)
    }

    /**
     * The status of the heart-rate sidecar of an activity, in its own file: the sidecar has its own lifecycle
     * (its own consent, its own tombstone) and its own failures must not hold the activity back (ADR-0020).
     */
    fun readRr(activityId: String): SyncStatus? {
        val path = Path(directory, "$activityId.rr.sync.json")
        if (!SystemFileSystem.exists(path)) return null
        return try {
            json.decodeFromString(
                SyncStatus.serializer(),
                SystemFileSystem.source(path).buffered().use { it.readString() },
            )
        } catch (e: SerializationException) {
            null
        }
    }

    fun writeRr(
        activityId: String,
        status: SyncStatus,
    ) {
        val target = Path(directory, "$activityId.rr.sync.json")
        val temp = Path(directory, "$activityId.rr.sync.json.tmp")
        SystemFileSystem.sink(temp, append = false).buffered().use {
            it.writeString(json.encodeToString(SyncStatus.serializer(), status))
        }
        SystemFileSystem.atomicMove(temp, target)
    }

    /**
     * Throws the status of an activity away (TDD-0011): the activity is deleted on this device, so its upload
     * state is meaningless. Without this, a new activity that reuses the id would inherit the old state.
     */
    fun delete(activityId: String) {
        val path = pathFor(activityId)
        if (SystemFileSystem.exists(path)) SystemFileSystem.delete(path)
    }

    /** Whether anything on this device was ever uploaded, tried or kept. */
    fun hasAny(): Boolean = SystemFileSystem.list(directory).any { it.name.endsWith(".sync.json") }

    /** How many activities of this device could be uploaded. */
    fun finishedCount(): Int = store.list().count { isFinished(it.activityId) }

    /** Another account takes everything on this device: every activity is due again. Safe to repeat. */
    fun startOver() = store.list().forEach { uploadAgain(it.activityId) }

    /**
     * Another account signs in and takes nothing of what is on this device. [exceptId] is the activity being recorded:
     * it belongs to who is signed in when it ends. Safe to repeat.
     */
    fun keepAll(exceptId: String? = null) =
        store.list().forEach { if (it.activityId != exceptId) write(it.activityId, SyncStatus(SyncState.KEPT_LOCAL)) }

    /** The activity is due again, for an account that may not have given the consents of its sidecars. */
    fun uploadAgain(activityId: String) {
        val inherited = SyncStatus(SyncState.QUEUED, inherited = true)
        // The sidecars first: a kill in between must not leave them to an account that would refuse and delete them.
        if (store.hasRr(activityId)) writeRr(activityId, inherited) else deleteRr(activityId)
        for (kind in SynapseSidecarKind.entries) {
            if (store.hasSynapse(activityId, kind)) {
                writeSynapse(activityId, kind, inherited)
            } else {
                deleteSynapse(activityId, kind)
            }
        }
        delete(activityId)
    }

    /** Throws the status of the heart-rate sidecar away. */
    fun deleteRr(activityId: String) {
        val path = Path(directory, "$activityId.rr.sync.json")
        if (SystemFileSystem.exists(path)) SystemFileSystem.delete(path)
    }

    /**
     * The status of one Synapse band sidecar of an activity (`<id>.synapse.sync.json`,
     * `<id>.synapse-raw.sync.json`): each has its own consent and its own failures, and none holds the activity back.
     */
    fun readSynapse(
        activityId: String,
        kind: SynapseSidecarKind,
    ): SyncStatus? {
        val path = synapsePath(activityId, kind)
        if (!SystemFileSystem.exists(path)) return null
        return try {
            json.decodeFromString(
                SyncStatus.serializer(),
                SystemFileSystem.source(path).buffered().use { it.readString() },
            )
        } catch (e: SerializationException) {
            null
        }
    }

    fun writeSynapse(
        activityId: String,
        kind: SynapseSidecarKind,
        status: SyncStatus,
    ) {
        val target = synapsePath(activityId, kind)
        val temp = Path(directory, "${target.name}.tmp")
        SystemFileSystem.sink(temp, append = false).buffered().use {
            it.writeString(json.encodeToString(SyncStatus.serializer(), status))
        }
        SystemFileSystem.atomicMove(temp, target)
    }

    /** Throws the status of one Synapse band sidecar away. */
    fun deleteSynapse(
        activityId: String,
        kind: SynapseSidecarKind,
    ) {
        val path = synapsePath(activityId, kind)
        if (SystemFileSystem.exists(path)) SystemFileSystem.delete(path)
    }

    private fun synapsePath(
        activityId: String,
        kind: SynapseSidecarKind,
    ) = Path(directory, "$activityId${kind.fileSuffix.removeSuffix(".bin")}.sync.json")
}
