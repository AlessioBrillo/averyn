package dev.averyn.client

import dev.averyn.analysis.ActivityAnalysis
import dev.averyn.api.ActivityDetails
import dev.averyn.api.ActivityPage
import dev.averyn.api.ActivitySummary
import dev.averyn.api.ClientConfig
import dev.averyn.api.ConsentGrant
import dev.averyn.api.FeedPage
import dev.averyn.api.FollowRequests
import dev.averyn.api.PrivacyZones
import dev.averyn.api.PublicActivity
import dev.averyn.api.PublicActivityPage
import dev.averyn.api.RelationResult
import dev.averyn.api.ReportRequest
import dev.averyn.api.SocialProfile
import dev.averyn.api.Track
import dev.averyn.api.UserCard
import dev.averyn.api.UserProfile
import dev.averyn.api.UserRef
import dev.averyn.api.VisibilityRequest
import dev.averyn.api.VisibilityResult
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.readRawBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement

/**
 * The read path of the server (TDD-0011): the list of the activities, one activity, its track and its analysis.
 *
 * Every call is safe to repeat: the reads are GETs, the saves replace a whole document, and the social writes (follow,
 * block, report, the answer to a request) are idempotent on the server (a repeated accept or decline that already
 * went through answers `404`, which the caller reads as done). A temporary failure is repeated at most
 * [MAX_RETRIES] times, waiting as long as the server asks (`Retry-After`); the analysis is the exception: a
 * `503` there means "it is being computed", not "it failed", and it is reported as such instead of being
 * retried in a loop.
 */
class AverynClient(
    serverUrl: String,
    private val http: HttpClient = defaultHttpClient(),
    private val sleeper: suspend (Long) -> Unit = { delay(it) },
    private val nowMs: () -> Long = { currentTimeMillis() },
) : ActivityReader {
    private val baseUrl = serverUrl.trimEnd('/')

    /** The public configuration of the server: the issuer, the client id and the versions (TDD-0011). */
    override suspend fun clientConfig(): ApiResult<ClientConfig> =
        get(path = "/v1/client-config", token = null) { json.decodeFromString(ClientConfig.serializer(), it) }

    /** One page of the activity list, newest first. [cursor] is the cursor of the page after the last one read. */
    override suspend fun listActivities(
        accessToken: String,
        cursor: String?,
        limit: Int,
    ): ApiResult<ActivityPage> =
        get(path = "/v1/activities?limit=$limit" + (cursor?.let { "&cursor=$it" } ?: ""), token = accessToken) {
            json.decodeFromString(ActivityPage.serializer(), it)
        }

    /** One activity of the account. */
    override suspend fun activity(
        accessToken: String,
        id: String,
    ): ApiResult<ActivitySummary> =
        get(
            path = "/v1/activities/$id",
            token = accessToken,
        ) { json.decodeFromString(ActivitySummary.serializer(), it) }

    /** The track of an activity, as GeoJSON. */
    override suspend fun track(
        accessToken: String,
        id: String,
    ): ApiResult<Track> =
        get(path = "/v1/activities/$id/track", token = accessToken) { json.decodeFromString(Track.serializer(), it) }

    /**
     * The analysis of an activity (the splits, the elevation and the series).
     *
     * A `503` is not a failure but a state: the server computes the analysis on the first read, and answers
     * `Retry-After` when it is busy. The app shows "in calcolo" and comes back.
     */
    override suspend fun analysis(
        accessToken: String,
        id: String,
    ): ApiResult<ActivityAnalysis> =
        get(
            path = "/v1/activities/$id/analysis",
            token = accessToken,
            busyOnServiceUnavailable = true,
        ) { json.decodeFromString(ActivityAnalysis.serializer(), it) }

    /** The caller's active consent grants (ADR-0021): the server also lists the revoked ones and the ones it does not
     *  offer any more, they are dropped here so no adapter reads a revoked scope as a grant. Fail-closed: an empty list when the server cannot
     *  be reached or answers unsuccessfully, so the adapter never self-grants RR recording. */
    override suspend fun consents(accessToken: String): ApiResult<List<ConsentGrant>> =
        consentRecords(accessToken).let { all ->
            ApiResult(all.value?.filter { it.revokedAt == null && it.offered }, all.failure)
        }

    /** Every consent the server has a record of, the revoked ones and the ones it does not offer any more too. */
    suspend fun consentRecords(accessToken: String): ApiResult<List<ConsentGrant>> =
        get(path = "/v1/consents", token = accessToken) { body ->
            when (val element = json.decodeFromString(JsonElement.serializer(), body)) {
                is JsonArray -> element.map { json.decodeFromString(ConsentGrant.serializer(), it.toString()) }
                else -> emptyList()
            }
        }

    suspend fun grantConsent(
        accessToken: String,
        scope: String,
    ): ApiResult<Unit> = get(path = "/v1/consents/$scope", token = accessToken, method = HttpMethod.Post) { }

    /** Also deletes what the server holds for [scope]; revoking what was never given is not an error. */
    suspend fun revokeConsent(
        accessToken: String,
        scope: String,
    ): ApiResult<Unit> = get(path = "/v1/consents/$scope", token = accessToken, method = HttpMethod.Delete) { }

    /** The profile of the account (TDD-0012). */
    override suspend fun profile(accessToken: String): ApiResult<UserProfile> =
        get(path = "/v1/profile", token = accessToken) { json.decodeFromString(UserProfile.serializer(), it) }

    /** The privacy zones of the account (TDD-0016). */
    override suspend fun privacyZones(accessToken: String): ApiResult<PrivacyZones> =
        get(path = "/v1/privacy-zones", token = accessToken) { json.decodeFromString(PrivacyZones.serializer(), it) }

    /** Replaces the privacy zones (TDD-0016): the server stores the list whole, so repeating the call is harmless. */
    override suspend fun savePrivacyZones(
        accessToken: String,
        zones: PrivacyZones,
    ): ApiResult<PrivacyZones> =
        get(
            path = "/v1/privacy-zones",
            token = accessToken,
            method = HttpMethod.Put,
            body = json.encodeToString(PrivacyZones.serializer(), zones),
        ) { json.decodeFromString(PrivacyZones.serializer(), it) }

    /** Deletes the account (ADR-0017): idempotent on the server, so a failed call can be repeated. */
    override suspend fun deleteAccount(accessToken: String): ApiResult<Unit> =
        get(path = "/v1/me", token = accessToken, method = HttpMethod.Delete) { }

    /** Replaces the profile (TDD-0012): the server stores it whole, so repeating the call is harmless. */
    override suspend fun saveProfile(
        accessToken: String,
        profile: UserProfile,
    ): ApiResult<UserProfile> =
        get(
            path = "/v1/profile",
            token = accessToken,
            method = HttpMethod.Put,
            body = json.encodeToString(UserProfile.serializer(), profile),
        ) { json.decodeFromString(UserProfile.serializer(), it) }

    // ---- social (TDD-0018, slice S1) ----

    /** The caller's own public profile. */
    suspend fun publicProfile(accessToken: String): ApiResult<SocialProfile> =
        get(
            path = "/v1/me/public-profile",
            token = accessToken,
        ) { json.decodeFromString(SocialProfile.serializer(), it) }

    /** Replaces the public profile. A `422` is a rule broken, a `409` a handle taken or changed too soon. */
    suspend fun savePublicProfile(
        accessToken: String,
        profile: SocialProfile,
    ): ApiResult<SocialProfile> =
        get(
            path = "/v1/me/public-profile",
            token = accessToken,
            method = HttpMethod.Put,
            body = json.encodeToString(SocialProfile.serializer(), profile),
        ) { json.decodeFromString(SocialProfile.serializer(), it) }

    /** Replaces the avatar with [image] (any common format, up to 5 MB); the server re-encodes it. */
    suspend fun uploadAvatar(
        accessToken: String,
        image: ByteArray,
    ): ApiResult<SocialProfile> =
        get(
            path = "/v1/me/avatar",
            token = accessToken,
            method = HttpMethod.Put,
            rawBody = image,
        ) { json.decodeFromString(SocialProfile.serializer(), it) }

    suspend fun deleteAvatar(accessToken: String): ApiResult<Unit> =
        get(path = "/v1/me/avatar", token = accessToken, method = HttpMethod.Delete) { }

    /** The avatar of a person the caller may see, as the JPEG the server stored. */
    suspend fun avatar(
        accessToken: String,
        userId: String,
    ): ApiResult<ByteArray> = fetchBytes(path = "/v1/users/$userId/avatar", token = accessToken)

    suspend fun userCard(
        accessToken: String,
        userId: String,
    ): ApiResult<UserCard> =
        get(path = "/v1/users/$userId", token = accessToken) { json.decodeFromString(UserCard.serializer(), it) }

    /** Resolves a handle (exact, case-insensitive). A handle that cannot exist is a `404` without a call. */
    suspend fun userByHandle(
        accessToken: String,
        handle: String,
    ): ApiResult<UserCard> {
        val h = handle.trim().removePrefix("@").lowercase()
        if (!SocialProfile.HANDLE.matches(h)) return ApiResult(failure = ApiFailure(ApiFailureKind.NOT_FOUND))
        return get(path = "/v1/users/by-handle/$h", token = accessToken) {
            json.decodeFromString(UserCard.serializer(), it)
        }
    }

    /** The activities of a person that the caller may see, newest first. */
    suspend fun userActivities(
        accessToken: String,
        userId: String,
        cursor: String? = null,
        limit: Int = DEFAULT_PAGE_SIZE,
    ): ApiResult<PublicActivityPage> =
        get(
            path = "/v1/users/$userId/activities?limit=$limit" + (cursor?.let { "&cursor=$it" } ?: ""),
            token = accessToken,
        ) { json.decodeFromString(PublicActivityPage.serializer(), it) }

    suspend fun userActivity(
        accessToken: String,
        userId: String,
        activityId: String,
    ): ApiResult<PublicActivity> =
        get(path = "/v1/users/$userId/activities/$activityId", token = accessToken) {
            json.decodeFromString(PublicActivity.serializer(), it)
        }

    /** The track of someone else's activity, with their privacy zones already cut out by the server. */
    suspend fun userTrack(
        accessToken: String,
        userId: String,
        activityId: String,
    ): ApiResult<Track> =
        get(path = "/v1/users/$userId/activities/$activityId/track", token = accessToken) {
            json.decodeFromString(Track.serializer(), it)
        }

    /** Sets the visibility of one of the caller's activities; `link` answers the share token. */
    suspend fun setVisibility(
        accessToken: String,
        activityId: String,
        visibility: String,
    ): ApiResult<VisibilityResult> =
        get(
            path = "/v1/activities/$activityId/visibility",
            token = accessToken,
            method = HttpMethod.Put,
            body = json.encodeToString(VisibilityRequest.serializer(), VisibilityRequest(visibility)),
        ) { json.decodeFromString(VisibilityResult.serializer(), it) }

    /** The caller's activities and those of the people they follow, newest first (TDD-0019). */
    suspend fun feed(
        accessToken: String,
        cursor: String? = null,
        limit: Int = FEED_PAGE_SIZE,
    ): ApiResult<FeedPage> =
        get(path = "/v1/feed?limit=$limit" + (cursor?.let { "&cursor=$it" } ?: ""), token = accessToken) {
            json.decodeFromString(FeedPage.serializer(), it)
        }

    /** Replaces title and description of one of the caller's activities; blank clears one. */
    suspend fun saveActivityDetails(
        accessToken: String,
        activityId: String,
        details: ActivityDetails,
    ): ApiResult<ActivityDetails> =
        get(
            path = "/v1/activities/$activityId/details",
            token = accessToken,
            method = HttpMethod.Put,
            body = json.encodeToString(ActivityDetails.serializer(), details),
        ) { json.decodeFromString(ActivityDetails.serializer(), it) }

    suspend fun follow(
        accessToken: String,
        userId: String,
    ): ApiResult<RelationResult> =
        get(path = "/v1/users/$userId/follow", token = accessToken, method = HttpMethod.Post) {
            json.decodeFromString(RelationResult.serializer(), it)
        }

    /** Cancels a request or stops following. */
    suspend fun unfollow(
        accessToken: String,
        userId: String,
    ): ApiResult<Unit> = get(path = "/v1/users/$userId/follow", token = accessToken, method = HttpMethod.Delete) { }

    /** The pending follow requests; the count is the badge. */
    suspend fun followRequests(accessToken: String): ApiResult<FollowRequests> =
        get(path = "/v1/me/follow-requests", token = accessToken) {
            json.decodeFromString(FollowRequests.serializer(), it)
        }

    suspend fun acceptFollower(
        accessToken: String,
        userId: String,
    ): ApiResult<Unit> =
        get(path = "/v1/me/follow-requests/$userId/accept", token = accessToken, method = HttpMethod.Post) { }

    suspend fun declineFollower(
        accessToken: String,
        userId: String,
    ): ApiResult<Unit> =
        get(path = "/v1/me/follow-requests/$userId/decline", token = accessToken, method = HttpMethod.Post) { }

    suspend fun removeFollower(
        accessToken: String,
        userId: String,
    ): ApiResult<Unit> = get(path = "/v1/me/followers/$userId", token = accessToken, method = HttpMethod.Delete) { }

    suspend fun followers(
        accessToken: String,
        userId: String,
    ): ApiResult<List<UserRef>> = userList("/v1/users/$userId/followers", accessToken)

    suspend fun following(
        accessToken: String,
        userId: String,
    ): ApiResult<List<UserRef>> = userList("/v1/users/$userId/following", accessToken)

    suspend fun blocks(accessToken: String): ApiResult<List<UserRef>> = userList("/v1/me/blocks", accessToken)

    suspend fun block(
        accessToken: String,
        userId: String,
    ): ApiResult<Unit> = get(path = "/v1/me/blocks/$userId", token = accessToken, method = HttpMethod.Put) { }

    suspend fun unblock(
        accessToken: String,
        userId: String,
    ): ApiResult<Unit> = get(path = "/v1/me/blocks/$userId", token = accessToken, method = HttpMethod.Delete) { }

    /** Reports a person or one of their activities. A `404` means the caller cannot see the target. */
    suspend fun report(
        accessToken: String,
        request: ReportRequest,
    ): ApiResult<Unit> =
        get(
            path = "/v1/reports",
            token = accessToken,
            method = HttpMethod.Post,
            body = json.encodeToString(ReportRequest.serializer(), request),
        ) { }

    private suspend fun userList(
        path: String,
        accessToken: String,
    ): ApiResult<List<UserRef>> =
        get(path = path, token = accessToken) { json.decodeFromString(ListSerializer(UserRef.serializer()), it) }

    /**
     * One call, with the repetitions of a temporary failure.
     *
     * @param busyOnServiceUnavailable when true, a `503` is reported as "busy" instead of being repeated: the
     *   analysis endpoint answers `503` while it computes.
     */
    private suspend fun <T> get(
        path: String,
        token: String?,
        busyOnServiceUnavailable: Boolean = false,
        method: HttpMethod = HttpMethod.Get,
        body: String? = null,
        rawBody: ByteArray? = null,
        decode: (String) -> T,
    ): ApiResult<T> {
        val raw = fetch(path, token, busyOnServiceUnavailable, method, body, rawBody)
        val bytes = raw.value ?: return ApiResult(failure = raw.failure)
        return try {
            ApiResult(value = decode(bytes.decodeToString()))
        } catch (e: Exception) {
            ApiResult(failure = ApiFailure(ApiFailureKind.UNEXPECTED, status = raw.status))
        }
    }

    private suspend fun fetchBytes(
        path: String,
        token: String?,
    ): ApiResult<ByteArray> =
        fetch(path, token, false, HttpMethod.Get, null, null).let { ApiResult(it.value, it.failure) }

    private class Fetched(
        val status: Int,
        val value: ByteArray?,
        val failure: ApiFailure?,
    )

    private suspend fun fetch(
        path: String,
        token: String?,
        busyOnServiceUnavailable: Boolean,
        method: HttpMethod,
        body: String?,
        rawBody: ByteArray?,
    ): Fetched {
        var attempt = 0
        while (true) {
            attempt++
            val response =
                try {
                    http.request("$baseUrl$path") {
                        this.method = method
                        token?.let { bearerAuth(it) }
                        if (body != null) {
                            contentType(ContentType.Application.Json)
                            setBody(body)
                        } else if (rawBody != null) {
                            // The server decides what the picture is; it never trusts this header.
                            contentType(ContentType.Application.OctetStream)
                            setBody(rawBody)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (attempt <= MAX_RETRIES) {
                        sleeper(backoffMs(attempt))
                        continue
                    }
                    return Fetched(0, null, ApiFailure(ApiFailureKind.TRANSIENT))
                }
            val status = response.status.value
            // The body is read in every case: an unread body would keep the connection busy.
            val bytes = response.readRawBytes()
            if (response.status.isSuccess()) return Fetched(status, bytes, null)
            val retryAfter = parseRetryAfterSeconds(response.headers["Retry-After"], nowMs())
            when (status) {
                401 -> return Fetched(status, null, ApiFailure(ApiFailureKind.UNAUTHORIZED, status = status))
                403 -> return Fetched(status, null, ApiFailure(ApiFailureKind.FORBIDDEN, status = status))
                404 -> return Fetched(status, null, ApiFailure(ApiFailureKind.NOT_FOUND, status = status))
                503 -> {
                    if (busyOnServiceUnavailable) {
                        return Fetched(
                            status,
                            null,
                            ApiFailure(ApiFailureKind.BUSY, status = status, retryAfterSeconds = retryAfter),
                        )
                    }
                    if (attempt <= MAX_RETRIES) {
                        sleeper(retryAfterMs(retryAfter, attempt))
                        continue
                    }
                    return Fetched(
                        status,
                        null,
                        ApiFailure(ApiFailureKind.TRANSIENT, status = status, retryAfterSeconds = retryAfter),
                    )
                }
                429 -> {
                    // The rate limiter says when to come back; a cap reached (follows, reports) does not.
                    if (retryAfter != null && attempt <= MAX_RETRIES) {
                        sleeper(retryAfterMs(retryAfter, attempt))
                        continue
                    }
                    return Fetched(
                        status,
                        null,
                        ApiFailure(ApiFailureKind.TRANSIENT, status = status, retryAfterSeconds = retryAfter),
                    )
                }
                in 500..599 -> {
                    if (attempt <= MAX_RETRIES) {
                        sleeper(retryAfterMs(retryAfter, attempt))
                        continue
                    }
                    return Fetched(
                        status,
                        null,
                        ApiFailure(ApiFailureKind.TRANSIENT, status = status, retryAfterSeconds = retryAfter),
                    )
                }
                else -> return Fetched(status, null, ApiFailure(ApiFailureKind.UNEXPECTED, status = status))
            }
        }
    }

    private fun retryAfterMs(
        retryAfterSeconds: Long?,
        attempt: Int,
    ): Long = (retryAfterSeconds?.times(1000) ?: backoffMs(attempt)).coerceAtMost(MAX_RETRY_AFTER_MS)

    private fun backoffMs(attempt: Int): Long = BACKOFF_BASE_MS * (1L shl (attempt - 1))

    companion object {
        /** The page size the client asks for: the same default the server uses. */
        const val DEFAULT_PAGE_SIZE = 50

        /** Smaller than a list page: the server reads one track per item of the feed. */
        const val FEED_PAGE_SIZE = 20

        /** How many times a temporary failure is repeated before the app is told about it. */
        const val MAX_RETRIES = 2

        private const val BACKOFF_BASE_MS = 500L
        private const val MAX_RETRY_AFTER_MS = 10_000L

        /** The HTTP client the apps use: the engine comes from the classpath (OkHttp / Darwin). */
        fun defaultHttpClient(): HttpClient =
            HttpClient {
                install(HttpTimeout) {
                    connectTimeoutMillis = 15_000
                    requestTimeoutMillis = 60_000
                }
            }

        /** A client for a server, with the default HTTP client. */
        fun create(serverUrl: String): AverynClient = AverynClient(serverUrl)

        private val json =
            Json {
                ignoreUnknownKeys = true
                // The profile is sent whole, defaults included: the server replaces the document.
                encodeDefaults = true
            }
    }
}
