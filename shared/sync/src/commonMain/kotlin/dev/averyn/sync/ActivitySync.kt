package dev.averyn.sync

import dev.averyn.tracking.ActivityStore
import dev.averyn.tracking.SynapseSidecarKind
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class SyncRunResult(
    val uploaded: Int,
    /** Activities left for a later run (network, server or auth trouble). */
    val retryable: Int,
    /** Activities the server rejected for good. */
    val permanent: Int,
    /** There was no access token, or the server refused it: sign in again, then run again. */
    val needsLogin: Boolean,
)

// The failures a later pass can still fix; the codes a SyncStatus carries (see syncPending).
private val RETRYABLE_HTTP = setOf("HTTP_408", "HTTP_429") + (500..599).map { "HTTP_$it" }

// The server read the file and refused its content: the same bytes get the same answer, whoever asks.
private val REFUSED_CONTENT = setOf("HTTP_413", "HTTP_422")

/**
 * Uploads finished activities to the server (TDD-0002): one idempotent `PUT /v1/activities/{id}` of the raw file
 * each, oldest first, and remembers the outcome in a [SyncStatusStore]. Retry timing and backoff belong to the
 * platform scheduler (WorkManager / BGTaskScheduler); this just does one pass when called.
 */
class ActivitySync internal constructor(
    private val store: ActivityStore,
    private val statuses: SyncStatusStore,
    private val http: HttpClient,
    serverUrl: String,
) {
    private val baseUrl = serverUrl.trimEnd('/')

    /**
     * Whether this pass may upload the raw band sidecar (up to 48 MB). Off by default: the caller turns it on only
     * on an unmetered network, or when the user chose to spend mobile data on it (ADR-0030). The feature sidecar
     * is small and always goes up. A property and not a parameter of [syncPending]: Swift sees no default arguments.
     */
    var rawUploads: Boolean = false

    /**
     * The scopes that may leave the phone: allowed on the phone and confirmed by the server (ADR-0043). A sidecar of
     * any other stays where it is and is never offered, so a refusal cannot delete it. Null on an app that has no
     * consents of its own (iOS): then only a sidecar [SyncStatus.inherited] waits.
     */
    var consentScopes: Set<String>? = null

    /** The user asked: what the server refused with a bare HTTP code (a wrong address, a proxy) is tried again. */
    var retryRefused: Boolean = false

    companion object {
        /** For the apps (and Swift): the HTTP engine is the platform's (OkHttp / Darwin). */
        fun create(
            store: ActivityStore,
            serverUrl: String,
        ): ActivitySync =
            ActivitySync(
                store,
                SyncStatusStore(store),
                HttpClient {
                    install(HttpTimeout) {
                        connectTimeoutMillis = 15_000
                        requestTimeoutMillis = 120_000
                    }
                },
                serverUrl,
            )
    }

    /** Releases the HTTP client; the apps create an [ActivitySync] per run (the server URL can change between runs). */
    fun close() = http.close()

    suspend fun syncPending(accessToken: String?): SyncRunResult {
        var uploaded = 0
        var retryable = 0
        var permanent = 0
        var needsLogin = false

        for (metadata in store.list().sortedBy { it.startedAtMs }) {
            val id = metadata.activityId
            val previous = statuses.read(id)
            if (previous?.state == SyncState.READY) {
                // The activity is up; its heart-rate sidecar may not be (it failed retryably, or it came into being
                // after the upload): it is tried again here, otherwise it would never go up.
                if (!sidecarPending(id) && !synapsePending(id)) continue
                if (accessToken == null) {
                    needsLogin = true
                    break
                }
                val errors = uploadSidecars(id, accessToken)
                if ("AUTH" in errors) {
                    needsLogin = true
                    break
                }
                if (errors.any { it == "NETWORK" || it in RETRYABLE_HTTP }) retryable++
                continue
            }
            if (previous?.state == SyncState.KEPT_LOCAL) continue
            if (previous?.state == SyncState.FAILED_PERMANENT && !triedAgain(previous)) continue
            if (!statuses.isFinished(id)) continue
            if (accessToken == null) {
                needsLogin = true
                break
            }

            val attempts = (previous?.attempts ?: 0) + 1
            statuses.write(id, SyncStatus(SyncState.UPLOADING, attempts, previous?.lastError))
            val response = upload(id, accessToken)
            val code = response?.status?.value
            val status =
                when (code) {
                    200, 201 ->
                        SyncStatus(
                            SyncState.READY,
                            attempts,
                            serverActivityId = serverIdOf(checkNotNull(response)),
                        )
                    401 -> SyncStatus(SyncState.FAILED_RETRYABLE, attempts, "AUTH")
                    null -> SyncStatus(SyncState.FAILED_RETRYABLE, attempts, "NETWORK")
                    // Distinct, permanent reasons the apps can explain (TDD-0006 R11): not "HTTP_403" / "HTTP_410".
                    403 -> forbidden(response, attempts)
                    410 -> SyncStatus(SyncState.FAILED_PERMANENT, attempts, "DELETED_ON_SERVER")
                    // The server holds another recording under this id: a reason of its own, not an "HTTP_409".
                    409 -> SyncStatus(SyncState.FAILED_PERMANENT, attempts, "CONFLICT")
                    // A server older than ADR-0044 does not know the sport: "Sync now" tries again.
                    422 if store.metadataOf(id)?.sport?.usesLocation == false ->
                        SyncStatus(SyncState.FAILED_PERMANENT, attempts, "HTTP_422_INDOOR")
                    // 404: no Averyn answers there (yet). The API has no such answer to an upload.
                    404, 408, 429, in 500..599 -> SyncStatus(SyncState.FAILED_RETRYABLE, attempts, "HTTP_$code")
                    else -> SyncStatus(SyncState.FAILED_PERMANENT, attempts, "HTTP_$code")
                }
            statuses.write(id, status)

            when (status.state) {
                SyncState.READY -> {
                    uploaded++
                    // The heart-rate sidecar goes up after the activity it belongs to, and never holds it back.
                    val errors = uploadSidecars(id, accessToken)
                    if ("AUTH" in errors) needsLogin = true
                    if (errors.any { it == "NETWORK" || it in RETRYABLE_HTTP }) retryable++
                }
                SyncState.FAILED_PERMANENT -> permanent++
                else -> retryable++
            }
            if (needsLogin || status.lastError == "AUTH") {
                needsLogin = true
                break // the same token would be refused for every other activity too
            }
            // A server that asked to slow down (or has no upload slot) is not asked again for every other activity:
            // the platform scheduler's backoff retries the pass. A deleted account refuses every upload alike.
            if (code == 429 || code == 503 || status.lastError == "ACCOUNT_DELETED") break
        }
        return SyncRunResult(uploaded, retryable, permanent, needsLogin)
    }

    /** The errors the sidecars of an activity ended in (none when all went up or none was due). */
    private suspend fun uploadSidecars(
        activityId: String,
        accessToken: String,
    ): Set<String> {
        val errors = mutableSetOf<String>()
        uploadRrSidecar(activityId, accessToken)?.lastError?.let(errors::add)
        for (kind in SynapseSidecarKind.entries) {
            if ("AUTH" in errors) break // the same token is refused for the next one too
            uploadSynapse(activityId, kind, accessToken)?.lastError?.let(errors::add)
        }
        return errors
    }

    /** The response, or null if the request could not be completed (no network, timeout, ...). */
    private suspend fun upload(
        activityId: String,
        accessToken: String,
    ): HttpResponse? =
        try {
            http.put("$baseUrl/v1/activities/$activityId") {
                bearerAuth(accessToken)
                contentType(ContentType("application", "x-ndjson"))
                setBody(store.readRaw(activityId))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }

    /**
     * Uploads the heart-rate sidecar of an activity, when it has one (ADR-0020/0021).
     *
     * The sidecar is a separate object with a separate consent: a refusal is permanent (the consent was
     * withdrawn or the data was deleted on the server) and the local copy goes with it, because the user
     * withdrew the consent for exactly that data.
     */
    private suspend fun uploadRrSidecar(
        activityId: String,
        accessToken: String,
    ): SyncStatus? {
        if (!sidecarPending(activityId)) return null
        val previous = statuses.readRr(activityId)
        val attempts = (previous?.attempts ?: 0) + 1
        val inherited = previous?.inherited == true
        statuses.writeRr(
            activityId,
            SyncStatus(SyncState.UPLOADING, attempts, previous?.lastError, inherited = inherited),
        )
        val response = uploadRrFile(activityId, accessToken)
        val code = response?.status?.value
        val status =
            when (code) {
                200, 201 -> SyncStatus(SyncState.READY, attempts)
                401 -> SyncStatus(SyncState.FAILED_RETRYABLE, attempts, "AUTH")
                null -> SyncStatus(SyncState.FAILED_RETRYABLE, attempts, "NETWORK")
                403 -> forbidden(response, attempts, inherited)
                410 -> SyncStatus(SyncState.FAILED_PERMANENT, attempts, "DELETED_ON_SERVER")
                404, 408, 429, in 500..599 -> SyncStatus(SyncState.FAILED_RETRYABLE, attempts, "HTTP_$code")
                else -> SyncStatus(SyncState.FAILED_PERMANENT, attempts, "HTTP_$code")
            }.copy(inherited = inherited)
        statuses.writeRr(activityId, status)
        // The consent is gone or the server deleted the data: the local copy goes too.
        if (status.lastError == "CONSENT_REVOKED" || status.lastError == "DELETED_ON_SERVER") {
            store.deleteRr(activityId)
        }
        return status
    }

    /**
     * What a 403 means, from what the server says: the account is deleted (the local copy stays, the user has not
     * withdrawn anything), or the consent of a sidecar is not granted (the local copy goes with it, unless it is
     * [inherited]). Anything else is not an answer of Averyn (a proxy, a firewall): it is tried again, and nothing is
     * deleted because of it.
     */
    private suspend fun forbidden(
        response: HttpResponse?,
        attempts: Int,
        inherited: Boolean = false,
    ): SyncStatus {
        val body =
            try {
                response?.bodyAsText().orEmpty()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ""
            }
        return when {
            "account" in body && "deleted" in body ->
                SyncStatus(SyncState.FAILED_PERMANENT, attempts, "ACCOUNT_DELETED")
            "consent not granted" in body ->
                if (inherited) {
                    SyncStatus(SyncState.QUEUED, attempts)
                } else {
                    SyncStatus(SyncState.FAILED_PERMANENT, attempts, "CONSENT_REVOKED")
                }
            else -> SyncStatus(SyncState.FAILED_RETRYABLE, attempts, "HTTP_403")
        }
    }

    private fun allowed(kind: SynapseSidecarKind) = kind == SynapseSidecarKind.FEATURES || rawUploads

    /** Whether a band sidecar this pass may send is neither on the server nor refused for good. */
    private fun synapsePending(activityId: String): Boolean =
        SynapseSidecarKind.entries.any { synapsePending(activityId, it) }

    private fun synapsePending(
        activityId: String,
        kind: SynapseSidecarKind,
    ): Boolean {
        if (!allowed(kind) || !store.hasSynapse(activityId, kind)) return false
        val scope = if (kind == SynapseSidecarKind.FEATURES) "signal_quality" else "raw_signals"
        return due(statuses.readSynapse(activityId, kind), scope)
    }

    /**
     * Uploads one Synapse band sidecar (ADR-0030): the bytes as they are, `PUT /v1/activities/{id}/synapse/{kind}`,
     * which the server answers with **204** (the activity sidecar answers 200/201, hence the separate mapping).
     * A refusal for consent or a deletion is permanent and takes the local copy with it, as for the heart-rate
     * sidecar; a 404 means the server does not have the activity yet, so a later pass tries again.
     */
    private suspend fun uploadSynapse(
        activityId: String,
        kind: SynapseSidecarKind,
        accessToken: String,
    ): SyncStatus? {
        if (!synapsePending(activityId, kind)) return null
        val previous = statuses.readSynapse(activityId, kind)
        val attempts = (previous?.attempts ?: 0) + 1
        val inherited = previous?.inherited == true
        statuses.writeSynapse(
            activityId,
            kind,
            SyncStatus(SyncState.UPLOADING, attempts, previous?.lastError, inherited = inherited),
        )
        val response = uploadSynapseFile(activityId, kind, accessToken)
        val code = response?.status?.value
        val status =
            when (code) {
                200, 201, 204 -> SyncStatus(SyncState.READY, attempts)
                401 -> SyncStatus(SyncState.FAILED_RETRYABLE, attempts, "AUTH")
                null -> SyncStatus(SyncState.FAILED_RETRYABLE, attempts, "NETWORK")
                403 -> forbidden(response, attempts, inherited)
                410 -> SyncStatus(SyncState.FAILED_PERMANENT, attempts, "DELETED_ON_SERVER")
                404 -> SyncStatus(SyncState.FAILED_RETRYABLE, attempts, "HTTP_404")
                // The quota does not free itself; the file stays on the device for the user to decide.
                507 -> SyncStatus(SyncState.FAILED_PERMANENT, attempts, "QUOTA_EXCEEDED")
                408, 429, in 500..599 -> SyncStatus(SyncState.FAILED_RETRYABLE, attempts, "HTTP_$code")
                else -> SyncStatus(SyncState.FAILED_PERMANENT, attempts, "HTTP_$code")
            }.copy(inherited = inherited)
        statuses.writeSynapse(activityId, kind, status)
        if (status.lastError == "CONSENT_REVOKED" || status.lastError == "DELETED_ON_SERVER") {
            store.deleteSynapse(activityId, kind)
        }
        return status
    }

    private suspend fun uploadSynapseFile(
        activityId: String,
        kind: SynapseSidecarKind,
        accessToken: String,
    ): HttpResponse? =
        try {
            http.put("$baseUrl/v1/activities/$activityId/synapse/${kind.pathSegment}") {
                bearerAuth(accessToken)
                contentType(ContentType.Application.OctetStream)
                setBody(store.readSynapse(activityId, kind))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }

    /** Whether the activity has a sidecar that is neither on the server nor refused for good. */
    private fun sidecarPending(activityId: String): Boolean {
        if (store.rrMetadataOf(activityId) == null) return false
        return due(statuses.readRr(activityId), "rr_recording")
    }

    private fun due(
        status: SyncStatus?,
        scope: String,
    ): Boolean =
        when {
            consentScopes?.let { scope !in it } ?: (status?.inherited == true) -> false
            status == null -> true
            status.state == SyncState.FAILED_PERMANENT -> triedAgain(status)
            else -> status.state != SyncState.READY
        }

    private fun triedAgain(status: SyncStatus): Boolean =
        retryRefused && status.lastError.orEmpty().startsWith("HTTP_") && status.lastError !in REFUSED_CONTENT

    /** The response, or null if the request could not be completed (no network, timeout, ...). */
    private suspend fun uploadRrFile(
        activityId: String,
        accessToken: String,
    ): HttpResponse? =
        try {
            http.put("$baseUrl/v1/activities/$activityId/rr") {
                bearerAuth(accessToken)
                contentType(ContentType("application", "x-ndjson"))
                setBody(store.readRrRaw(activityId))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }

    private suspend fun serverIdOf(response: HttpResponse): String? =
        try {
            Json
                .parseToJsonElement(response.bodyAsText())
                .jsonObject["id"]
                ?.jsonPrimitive
                ?.content
        } catch (e: Exception) {
            null // the activity is on the server regardless; the id is only a convenience
        }
}
