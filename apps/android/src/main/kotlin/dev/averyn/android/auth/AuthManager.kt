package dev.averyn.android.auth

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.core.net.toUri
import dev.averyn.android.BuildConfig
import dev.averyn.api.Api
import dev.averyn.api.ClientCompatibility
import dev.averyn.api.IdentityDeletion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.openid.appauth.AppAuthConfiguration
import net.openid.appauth.AuthState
import net.openid.appauth.AuthorizationException
import net.openid.appauth.AuthorizationRequest
import net.openid.appauth.AuthorizationResponse
import net.openid.appauth.AuthorizationService
import net.openid.appauth.AuthorizationServiceConfiguration
import net.openid.appauth.EndSessionRequest
import net.openid.appauth.ResponseTypeValues
import net.openid.appauth.TokenResponse
import net.openid.appauth.connectivity.ConnectionBuilder
import net.openid.appauth.connectivity.DefaultConnectionBuilder
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

/** Where the IdP sends the user back after sign-in; must match the app registered by idp-init.sh. */
private const val REDIRECT_URI = "dev.averyn.app:/oauth2redirect"

/** AppAuth reports every async result as (value, error), exactly one of them set. */
private fun <T> Continuation<T>.finish(
    value: T?,
    error: Exception?,
    fallbackMessage: String,
) {
    if (value != null) resume(value) else resumeWithException(error ?: IllegalStateException(fallbackMessage))
}

/** Whether [url] is on the scheme, host and port of [issuer]. */
internal fun sameOrigin(
    issuer: String,
    url: String,
): Boolean {
    fun origin(text: String) =
        runCatching { URI(text) }.getOrNull()?.takeIf { it.host != null }?.let { Triple(it.scheme, it.host, it.port) }
    return origin(url) != null && origin(url) == origin(issuer)
}

/** SHA-256 of [parts], in hexadecimal. The separator cannot be in a URL or in a subject. */
internal fun digestOf(vararg parts: String): String =
    MessageDigest
        .getInstance("SHA-256")
        .digest(parts.joinToString("\n").encodeToByteArray())
        .joinToString("") { "%02x".format(it) }

/** Debug builds only: like AppAuth's default builder, but it also opens plain-HTTP URLs (the dev stack). */
private object CleartextConnectionBuilder : ConnectionBuilder {
    override fun openConnection(uri: Uri): HttpURLConnection =
        (URL(uri.toString()).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 10_000
            instanceFollowRedirects = false
        }
}

/**
 * The server this app syncs to, and the OIDC session with that server's identity provider (ADR-0011): the app
 * is given only the server URL; the issuer and client id come from `GET /v1/client-config`. Authorization code
 * with PKCE in the system browser (AppAuth, RFC 8252); the session is stored encrypted ([TokenStorage]).
 *
 * Debug builds accept a plain-HTTP issuer so the dev stack on a LAN address works; release builds require HTTPS.
 */
class AuthManager(
    private val context: Context,
    /** Called when the session ends (sign-out, or a refresh the identity provider refused). */
    private val onSessionEnded: (() -> Unit)? = null,
) {
    private val prefs = context.getSharedPreferences("averyn", Context.MODE_PRIVATE)
    private val storage = TokenStorage(File(context.filesDir, "auth.bin"))
    private val debuggable = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    private val connectionBuilder: ConnectionBuilder =
        if (debuggable) CleartextConnectionBuilder else DefaultConnectionBuilder.INSTANCE
    private val service by lazy {
        AuthorizationService(
            context,
            AppAuthConfiguration
                .Builder()
                .setConnectionBuilder(connectionBuilder)
                .setSkipIssuerHttpsCheck(debuggable)
                .build(),
        )
    }
    private var state: AuthState? = storage.read()?.let { runCatching { AuthState.jsonDeserialize(it) }.getOrNull() }

    var serverUrl: String?
        get() = prefs.getString(KEY_SERVER_URL, null)
        set(value) {
            val normalized = value?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() }
            // Another server is another account: the old server's token must never be sent to the new one, and
            // its copy on the phone is not the new server's history.
            if (state != null && normalized != serverUrl) signOut()
            prefs.edit { putString(KEY_SERVER_URL, normalized) }
        }

    val isSignedIn: Boolean get() = state?.isAuthorized == true

    /**
     * Which account of which server is signed in, as a digest that only serves to be compared; null when none is, or
     * when the identity provider does not say who it is.
     */
    val accountKey: String?
        get() {
            if (!isSignedIn) return null
            prefs.getString(KEY_ACCOUNT, null)?.let { return it }
            // A refresh can answer without an identity token: what the sign-in said is remembered.
            val token = state?.parsedIdToken ?: return null
            val key = digestOf(serverUrl.orEmpty(), token.issuer, token.subject)
            prefs.edit { putString(KEY_ACCOUNT, key) }
            return key
        }

    /** The account the sync states on this phone are about. It outlives the session. */
    var syncOwner: String?
        get() = prefs.getString(KEY_SYNC_OWNER, null)
        set(value) = prefs.edit { putString(KEY_SYNC_OWNER, value) }

    /** The intent that opens the system browser at the IdP's login page. Throws if the server cannot be reached. */
    suspend fun signInIntent(): Intent =
        // offline_access: a refresh token, so background sync keeps working.
        authorizationIntent("openid offline_access")

    private suspend fun authorizationIntent(
        scope: String,
        prompt: String? = null,
    ): Intent {
        val server = checkNotNull(serverUrl) { "no server URL" }
        val config = withContext(Dispatchers.IO) { fetchClientConfig(server) }
        rememberServerConfig(config)
        val issuer = config.issuer
        val discoveryUrl = "${issuer.trimEnd('/')}/.well-known/openid-configuration"
        val configuration =
            suspendCoroutine { cont ->
                AuthorizationServiceConfiguration.fetchFromUrl(
                    discoveryUrl.toUri(),
                    { config, error -> cont.finish(config, error, "discovery failed") },
                    connectionBuilder,
                )
            }
        val request =
            AuthorizationRequest
                .Builder(configuration, config.clientId, ResponseTypeValues.CODE, REDIRECT_URI.toUri())
                .setScope(scope)
                .setPrompt(prompt)
                .build()
        return service.getAuthorizationRequestIntent(request)
    }

    /** Finishes sign-in from the browser's result intent: exchanges the code for tokens and stores the session. */
    suspend fun completeSignIn(data: Intent) {
        val fresh = exchange(data)
        prefs.edit { remove(KEY_ACCOUNT) }
        persist(fresh)
    }

    private suspend fun exchange(data: Intent): AuthState {
        val response =
            AuthorizationResponse.fromIntent(data)
                ?: throw AuthorizationException.fromIntent(data) ?: IllegalStateException("sign-in cancelled")
        val tokens =
            suspendCoroutine<TokenResponse> { cont ->
                service.performTokenRequest(response.createTokenExchangeRequest()) { token, error ->
                    cont.finish(token, error, "token request failed")
                }
            }
        return AuthState().apply {
            update(response, null)
            update(tokens, null)
        }
    }

    /** Whether the identity provider lets a person delete their own sign-in (ADR-0038). */
    val canDeleteSignIn: Boolean get() = deletionUrl != null && prefs.getString(KEY_DELETE_SCOPE, null) != null

    private val deletionUrl: String? get() = prefs.getString(KEY_DELETE_URL, null)

    /**
     * A new sign-in before a deletion: it proves who holds the phone, and gets the one token that can delete the
     * sign-in.
     */
    suspend fun deletionIntent(): Intent =
        authorizationIntent("openid ${prefs.getString(KEY_DELETE_SCOPE, null)}", prompt = "login")

    /** The token of [deletionIntent], never stored; null when another person signed in: nothing may be deleted then. */
    suspend fun completeDeletionSignIn(data: Intent): String? {
        val fresh = exchange(data)
        val person = state?.parsedIdToken?.subject
        return fresh.accessToken.takeIf { person != null && person == fresh.parsedIdToken?.subject }
    }

    /** Deletes the sign-in at the identity provider, after the data of the account. False when it is still there. */
    suspend fun deleteSignIn(token: String): Boolean =
        withContext(Dispatchers.IO) {
            try {
                val connection = connectionBuilder.openConnection(checkNotNull(deletionUrl).toUri())
                try {
                    connection.requestMethod = "DELETE"
                    connection.setRequestProperty("Authorization", "Bearer $token")
                    connection.responseCode in 200..299
                } finally {
                    connection.disconnect()
                }
            } catch (_: IOException) {
                false
            }
        }

    /** Opens the browser to end the session of the identity provider too; null when there is none to end. */
    fun endSessionIntent(): Intent? {
        val current = state ?: return null
        val configuration = current.authorizationServiceConfiguration ?: return null
        if (configuration.endSessionEndpoint == null) return null
        val request =
            EndSessionRequest
                .Builder(configuration)
                .setIdTokenHint(current.idToken)
                .setPostLogoutRedirectUri(REDIRECT_URI.toUri())
                .build()
        return service.getEndSessionRequestIntent(request)
    }

    /**
     * An access token that is valid now (refreshing it if needed), or null if the user is not signed in or the
     * IdP refused the refresh token (then the session is dropped: sign in again). Throws on transient trouble
     * such as no network: the caller retries later.
     */
    suspend fun freshAccessToken(): String? =
        // One refresh at a time: the consent refresh, the sync worker and the screens ask together, and a refresh
        // token the IdP rotates is valid once. The second caller waits and then reads the state the first one left.
        tokenLock.withLock {
            val current = state ?: return@withLock null
            try {
                val token =
                    suspendCoroutine<String> { cont ->
                        current.performActionWithFreshTokens(service) { accessToken, _, error ->
                            cont.finish(accessToken, error, "no access token")
                        }
                    }
                persist(current) // a refresh changes the stored tokens
                token
            } catch (e: AuthorizationException) {
                if (e.type != AuthorizationException.TYPE_OAUTH_TOKEN_ERROR) throw e
                signOut()
                null
            }
        }

    private val tokenLock = Mutex()

    /** Forgets the session on this device; [endSessionIntent] ends the one of the browser, and needs a screen. */
    fun signOut() {
        state = null
        storage.clear()
        prefs.edit { remove(KEY_ACCOUNT) }
        onSessionEnded?.invoke()
    }

    /**
     * Reads the configuration of the server again, without blocking anything (TDD-0011).
     *
     * The versions it carries say whether this app and this server still fit together: the app warns, it
     * never refuses to work.
     */
    suspend fun refreshServerConfig() {
        val server = serverUrl ?: return
        val config =
            runCatching { withContext(Dispatchers.IO) { fetchClientConfig(server) } }.getOrNull() ?: return
        rememberServerConfig(config)
    }

    /**
     * How this app and the server fit together (TDD-0011).
     *
     * The answer comes from the last configuration that was read: the warning is shown even when the server
     * cannot be reached right now.
     */
    fun compatibility(): ClientCompatibility =
        Api.checkCompatibility(
            serverApiVersion = prefs.getInt(KEY_API_VERSION, Api.API_VERSION),
            supportedApiVersion = Api.SUPPORTED_API_VERSION,
            minClientVersion = prefs.getString(KEY_MIN_CLIENT_VERSION, null),
            clientVersion = BuildConfig.VERSION_NAME,
        )

    /**
     * The style of the map the server advertises (`mapStyleUrl`), as of the last configuration that was read; null
     * before the app ever reached the server. Whoever serves the style sees the area the user looks at.
     */
    val mapStyleUrl: String?
        get() = prefs.getString(KEY_MAP_STYLE_URL, null)

    /** The operator's privacy notice and terms (http or https), as of the last configuration; null when it has none. */
    val privacyPolicyUrl: String?
        get() = prefs.getString(KEY_PRIVACY_URL, null)

    val termsUrl: String?
        get() = prefs.getString(KEY_TERMS_URL, null)

    /**
     * Whether the server has the social part (ADR-0036), as of the last configuration that was read; true before one is.
     * A state: the tab goes away as soon as the server says so.
     */
    var social: Boolean by mutableStateOf(prefs.getBoolean(KEY_SOCIAL, true))
        private set

    private fun rememberServerConfig(config: ServerConfig) {
        social = config.social
        prefs.edit {
            putString(KEY_PRIVACY_URL, config.privacyPolicyUrl)
            putString(KEY_TERMS_URL, config.termsUrl)
            putInt(KEY_API_VERSION, config.apiVersion)
            putString(KEY_MIN_CLIENT_VERSION, config.minClientVersion)
            putString(KEY_MAP_STYLE_URL, config.mapStyleUrl)
            putString(KEY_DELETE_URL, config.deletion?.url)
            putString(KEY_DELETE_SCOPE, config.deletion?.scope)
            putBoolean(KEY_SOCIAL, config.social)
        }
    }

    private fun persist(newState: AuthState) {
        state = newState
        storage.write(newState.jsonSerializeString())
    }

    /** `GET /v1/client-config` (public): the issuer, the public client id and the versions (TDD-0011). */
    private fun fetchClientConfig(server: String): ServerConfig {
        val connection = URL("$server/v1/client-config").openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        return try {
            check(connection.responseCode == 200) { "server answered ${connection.responseCode}" }
            val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            ServerConfig(
                issuer = json.getString("issuer"),
                clientId = json.getString("clientId"),
                apiVersion = json.optInt("apiVersion", Api.API_VERSION),
                minClientVersion = if (json.isNull("minClientVersion")) null else json.optString("minClientVersion"),
                mapStyleUrl = if (json.isNull("mapStyleUrl")) null else json.optString("mapStyleUrl").ifBlank { null },
                privacyPolicyUrl = optionalUrl(json, "privacyPolicyUrl"),
                termsUrl = optionalUrl(json, "termsUrl"),
                deletion = identityDeletion(json),
                social = json.optBoolean("social", true),
            )
        } finally {
            connection.disconnect()
        }
    }

    /** What the server says about itself: the sign-in part and the versions (TDD-0011). */
    private data class ServerConfig(
        val issuer: String,
        val clientId: String,
        val apiVersion: Int,
        val minClientVersion: String?,
        val mapStyleUrl: String?,
        val privacyPolicyUrl: String?,
        val termsUrl: String?,
        val deletion: IdentityDeletion?,
        val social: Boolean,
    )

    /** The address gets a token of the person, so it counts only on the origin of the issuer (ADR-0038). */
    private fun identityDeletion(json: JSONObject): IdentityDeletion? {
        val value = json.optJSONObject("identityDeletion") ?: return null
        val url = value.optString("url")
        return IdentityDeletion(url, value.optString("scope")).takeIf { sameOrigin(json.getString("issuer"), url) }
    }

    /** A link the server advertises, kept only if it is an http(s) URL: the app opens it. */
    private fun optionalUrl(
        json: JSONObject,
        name: String,
    ): String? {
        if (json.isNull(name)) return null
        val value = json.optString(name).trim()
        val scheme = runCatching { URL(value).protocol }.getOrNull()
        return if (scheme == "https" || scheme == "http") value else null
    }

    private companion object {
        const val KEY_SERVER_URL = "server_url"
        const val KEY_ACCOUNT = "account"
        const val KEY_SYNC_OWNER = "sync_owner"
        const val KEY_API_VERSION = "api_version"
        const val KEY_MIN_CLIENT_VERSION = "min_client_version"
        const val KEY_MAP_STYLE_URL = "map_style_url"
        const val KEY_PRIVACY_URL = "privacy_policy_url"
        const val KEY_TERMS_URL = "terms_url"
        const val KEY_DELETE_URL = "identity_delete_url"
        const val KEY_DELETE_SCOPE = "identity_delete_scope"
        const val KEY_SOCIAL = "social"
    }
}
