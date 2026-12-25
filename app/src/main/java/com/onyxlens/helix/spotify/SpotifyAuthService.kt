package com.onyxlens.helix.spotify

import com.onyxlens.helix.auth.CryptoStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom

sealed interface SpotifyAuthState {
    data object NotConfigured : SpotifyAuthState
    data object SignedOut : SpotifyAuthState
    data object Authorizing : SpotifyAuthState
    data object SignedIn : SpotifyAuthState
    data class Failed(val message: String) : SpotifyAuthState
}

sealed interface SpotifyCallbackResult {
    data object SignedIn : SpotifyCallbackResult
    data class Denied(val error: String) : SpotifyCallbackResult
    data class Rejected(val reason: String) : SpotifyCallbackResult
    data class Failed(val message: String) : SpotifyCallbackResult
}

/** Outcome of obtaining or refreshing a bearer token, preserving transient errors for callers. */
sealed interface SpotifyTokenResult {
    data class Token(val accessToken: String) : SpotifyTokenResult
    data object SignedOut : SpotifyTokenResult
    data class RateLimited(val retryAfterSeconds: Long?) : SpotifyTokenResult
    data class HttpError(val code: Int) : SpotifyTokenResult
    data class NetworkError(val detail: String) : SpotifyTokenResult
    data object Malformed : SpotifyTokenResult
}

/** Supplies Web API bearer tokens; refreshes transparently. */
interface SpotifyTokenSource {
    suspend fun accessToken(): String?

    /** Called after a 401 for [stale]; returns a usable replacement token or null (signed out). */
    suspend fun refreshAfterUnauthorized(stale: String): String?

    suspend fun accessTokenResult(): SpotifyTokenResult =
        accessToken()?.let { SpotifyTokenResult.Token(it) } ?: SpotifyTokenResult.SignedOut

    suspend fun refreshAfterUnauthorizedResult(stale: String): SpotifyTokenResult =
        refreshAfterUnauthorized(stale)?.let { SpotifyTokenResult.Token(it) } ?: SpotifyTokenResult.SignedOut
}

/**
 * Zero-secret OAuth2 PKCE service. Deliberately independent of `BiometricLockManager`: the callback is consumed
 * (and the one-shot state/verifier cleared) even while the session is biometric-locked.
 */
class SpotifyAuthService(
    private val client: OkHttpClient,
    private val store: CryptoStore,
    private val config: SpotifyClientConfig,
    private val scope: CoroutineScope,
    private val accountsBaseUrl: String = DEFAULT_ACCOUNTS_URL,
    private val clock: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
) : SpotifyTokenSource {

    private val json = Json { ignoreUnknownKeys = true }
    private val tokenMutex = Mutex()
    private val _state = MutableStateFlow<SpotifyAuthState>(SpotifyAuthState.SignedOut)
    val state: StateFlow<SpotifyAuthState> = _state.asStateFlow()

    @Serializable
    private data class TokenResponse(
        @SerialName("access_token") val accessToken: String,
        @SerialName("refresh_token") val refreshToken: String? = null,
        @SerialName("expires_in") val expiresIn: Long = 3600,
        @SerialName("scope") val scope: String? = null,
    )

    private sealed interface TokenOutcome {
        data class Ok(val token: TokenResponse) : TokenOutcome
        data class Rejected(val code: Int, val retryAfterSeconds: Long? = null) : TokenOutcome
        data class NetworkFailure(val message: String) : TokenOutcome
        data class Malformed(val message: String) : TokenOutcome
    }

    private sealed interface CallbackCheck {
        data class Ready(val code: String, val verifier: String, val clientId: String) : CallbackCheck
        data class Done(val result: SpotifyCallbackResult) : CallbackCheck
    }

    /**
     * Recomputes configured / signed-in state from the store (call at startup and after a client-id change).
     * Tokens stored before a scope expansion lack [KEY_SCOPES] (or miss a required scope) and are cleared once so
     * the user completes a single PKCE re-sign-in for the updated scopes.
     */
    suspend fun refreshState() {
        tokenMutex.withLock {
            val clientId = config.clientId()
            if (clientId == null) {
                _state.value = SpotifyAuthState.NotConfigured
                return@withLock
            }
            val hasTokens = store.getString(KEY_REFRESH) != null || store.getString(KEY_ACCESS) != null
            if (hasTokens && !hasRequiredScopes(store.getString(KEY_SCOPES))) {
                wipeTokens()
                _state.value = SpotifyAuthState.SignedOut
                return@withLock
            }
            _state.value = if (hasTokens) SpotifyAuthState.SignedIn else SpotifyAuthState.SignedOut
        }
    }

    /** Generates verifier + state, persists them (one-shot) and returns the authorize URL to open in the browser. */
    suspend fun beginAuthorization(): Result<String> = tokenMutex.withLock {
        val clientId = config.clientId()
        if (clientId == null) {
            _state.value = SpotifyAuthState.NotConfigured
            Result.failure(IllegalStateException(NOT_CONFIGURED))
        } else {
            val verifier = Pkce.newVerifier(random)
            val state = Pkce.newState(random)
            store.putString(KEY_VERIFIER, verifier)
            store.putString(KEY_PENDING_STATE, state)
            val url = "$accountsBaseUrl/authorize".toHttpUrl().newBuilder()
                .addQueryParameter("client_id", clientId)
                .addQueryParameter("response_type", "code")
                .addQueryParameter("redirect_uri", REDIRECT_URI)
                .addQueryParameter("code_challenge_method", "S256")
                .addQueryParameter("code_challenge", Pkce.challengeS256(verifier))
                .addQueryParameter("state", state)
                .addQueryParameter("scope", SCOPES.joinToString(" "))
                .build()
            _state.value = SpotifyAuthState.Authorizing
            Result.success(url.toString())
        }
    }

    /** Fire-and-forget entry for the callback trampoline; returns immediately. */
    fun onCallback(uri: String) {
        scope.launch { handleCallback(uri) }
    }

    suspend fun handleCallback(uri: String): SpotifyCallbackResult {
        val params = parseCallback(uri) ?: return SpotifyCallbackResult.Rejected("Unrecognised callback")
        return tokenMutex.withLock { handleParsedCallbackLocked(params) }
    }

    private suspend fun handleParsedCallbackLocked(params: Map<String, String>): SpotifyCallbackResult {
        // Consume the one-shot verifier + state inside the lock so duplicate deliveries cannot both exchange.
        val verifier = store.getString(KEY_VERIFIER)
        val expectedState = store.getString(KEY_PENDING_STATE)
        store.remove(KEY_VERIFIER)
        store.remove(KEY_PENDING_STATE)
        return when (val checked = validateCallbackLocked(params, verifier, expectedState)) {
            is CallbackCheck.Done -> checked.result
            is CallbackCheck.Ready -> withContext(NonCancellable) { exchangeCodeLocked(checked) }
        }
    }

    private suspend fun validateCallbackLocked(
        params: Map<String, String>,
        verifier: String?,
        expectedState: String?,
    ): CallbackCheck {
        val error = params["error"]
        val code = params["code"]?.takeIf { it.isNotBlank() }
        val stateMatches = expectedState != null &&
            MessageDigest.isEqual(params["state"].orEmpty().toByteArray(), expectedState.toByteArray())
        return when {
            verifier == null || expectedState == null ->
                CallbackCheck.Done(rejected("No authorization in progress", false))
            !stateMatches -> CallbackCheck.Done(rejected("State mismatch", true))
            error != null -> {
                _state.value = SpotifyAuthState.SignedOut
                CallbackCheck.Done(SpotifyCallbackResult.Denied(error))
            }
            code == null -> CallbackCheck.Done(rejected("Missing code", true))
            else -> config.clientId()?.let { CallbackCheck.Ready(code, verifier, it) }
                ?: CallbackCheck.Done(rejected(NOT_CONFIGURED, true))
        }
    }

    private suspend fun exchangeCodeLocked(ready: CallbackCheck.Ready): SpotifyCallbackResult {
        val form = FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("code", ready.code)
            .add("redirect_uri", REDIRECT_URI)
            .add("client_id", ready.clientId)
            .add("code_verifier", ready.verifier)
            .build()
        return when (val outcome = postToken(form)) {
            is TokenOutcome.Ok -> {
                val grantedScopes = outcome.token.scope?.takeIf { it.isNotBlank() } ?: SCOPES.joinToString(" ")
                if (!hasRequiredScopes(grantedScopes)) {
                    wipeTokens()
                    failed("Missing required Spotify scopes. Sign in again and approve access.")
                } else {
                    persist(outcome.token, previousRefresh = null, grantedScopes = grantedScopes)
                    _state.value = SpotifyAuthState.SignedIn
                    SpotifyCallbackResult.SignedIn
                }
            }
            is TokenOutcome.Rejected -> failed("Token exchange rejected (HTTP ${outcome.code})")
            is TokenOutcome.NetworkFailure -> failed(outcome.message)
            is TokenOutcome.Malformed -> failed(outcome.message)
        }
    }

    override suspend fun accessToken(): String? = (accessTokenResult() as? SpotifyTokenResult.Token)?.accessToken

    override suspend fun refreshAfterUnauthorized(stale: String): String? =
        (refreshAfterUnauthorizedResult(stale) as? SpotifyTokenResult.Token)?.accessToken

    override suspend fun accessTokenResult(): SpotifyTokenResult = accessTokenResult(rateLimit = null)

    override suspend fun refreshAfterUnauthorizedResult(stale: String): SpotifyTokenResult =
        refreshAfterUnauthorizedResult(stale, rateLimit = null)

    internal suspend fun accessTokenResult(rateLimit: SpotifyRateLimit?): SpotifyTokenResult = tokenMutex.withLock {
        if (!hasRequiredScopes(store.getString(KEY_SCOPES))) {
            wipeTokens()
            _state.value = if (config.clientId() == null) SpotifyAuthState.NotConfigured else SpotifyAuthState.SignedOut
            return@withLock SpotifyTokenResult.SignedOut
        }
        val access = store.getString(KEY_ACCESS)
        val expiry = store.getString(KEY_EXPIRY)?.toLongOrNull() ?: 0L
        if (access != null && clock() < expiry - EXPIRY_SKEW_MS) {
            return@withLock SpotifyTokenResult.Token(access)
        }
        renew(rateLimit)
    }

    internal suspend fun refreshAfterUnauthorizedResult(
        stale: String,
        rateLimit: SpotifyRateLimit?,
    ): SpotifyTokenResult = tokenMutex.withLock {
        if (!hasRequiredScopes(store.getString(KEY_SCOPES))) {
            wipeTokens()
            _state.value = if (config.clientId() == null) SpotifyAuthState.NotConfigured else SpotifyAuthState.SignedOut
            return@withLock SpotifyTokenResult.SignedOut
        }
        val current = store.getString(KEY_ACCESS)
        if (current != null && current != stale) return@withLock SpotifyTokenResult.Token(current)
        renew(rateLimit)
    }

    suspend fun signOut() {
        tokenMutex.withLock {
            wipeTokens()
            store.remove(KEY_VERIFIER)
            store.remove(KEY_PENDING_STATE)
            _state.value = if (config.clientId() == null) SpotifyAuthState.NotConfigured else SpotifyAuthState.SignedOut
        }
    }

    /**
     * Spotify gives a new refresh token and drops the old one. So an exchange that has started is finished and stored,
     * also when nobody waits for the answer any more: without it the sign-in would be lost.
     */
    private suspend fun renew(rateLimit: SpotifyRateLimit?): SpotifyTokenResult =
        withContext(NonCancellable) { refreshLocked(rateLimit) }

    private suspend fun refreshLocked(rateLimit: SpotifyRateLimit?): SpotifyTokenResult {
        val wait = rateLimit?.leftSeconds()?.takeIf { it > 0 }
        return if (wait != null) SpotifyTokenResult.RateLimited(wait) else refreshWhenAllowedLocked(rateLimit)
    }

    private suspend fun refreshWhenAllowedLocked(rateLimit: SpotifyRateLimit?): SpotifyTokenResult {
        val refresh = store.getString(KEY_REFRESH)
        val clientId = config.clientId()
        val storedScopes = store.getString(KEY_SCOPES)
        return if (refresh == null || clientId == null || storedScopes == null || !hasRequiredScopes(storedScopes)) {
            wipeTokens()
            _state.value = if (clientId == null) SpotifyAuthState.NotConfigured else SpotifyAuthState.SignedOut
            SpotifyTokenResult.SignedOut
        } else {
            val form = FormBody.Builder()
                .add("grant_type", "refresh_token")
                .add("refresh_token", refresh)
                .add("client_id", clientId)
                .build()
            applyRefreshOutcome(postToken(form), refresh, storedScopes, rateLimit)
        }
    }

    private suspend fun applyRefreshOutcome(
        outcome: TokenOutcome,
        previousRefresh: String,
        storedScopes: String,
        rateLimit: SpotifyRateLimit?,
    ): SpotifyTokenResult = when (outcome) {
        is TokenOutcome.Ok -> {
            val updatedScopes = outcome.token.scope?.takeIf { it.isNotBlank() } ?: storedScopes
            if (!hasRequiredScopes(updatedScopes)) {
                wipeTokens()
                _state.value = SpotifyAuthState.SignedOut
                SpotifyTokenResult.SignedOut
            } else {
                persist(outcome.token, previousRefresh = previousRefresh, grantedScopes = updatedScopes)
                SpotifyTokenResult.Token(outcome.token.accessToken)
            }
        }
        is TokenOutcome.Rejected -> when (outcome.code) {
            // Refresh token revoked/invalid: signed out, never retried with the same token.
            HTTP_BAD_REQUEST, HTTP_UNAUTHORIZED -> {
                wipeTokens()
                _state.value = SpotifyAuthState.SignedOut
                SpotifyTokenResult.SignedOut
            }
            HTTP_TOO_MANY_REQUESTS -> {
                rateLimit?.refused(outcome.retryAfterSeconds)
                SpotifyTokenResult.RateLimited(rateLimit?.leftSeconds() ?: outcome.retryAfterSeconds)
            }
            else -> SpotifyTokenResult.HttpError(outcome.code)
        }
        is TokenOutcome.NetworkFailure -> SpotifyTokenResult.NetworkError(outcome.message)
        is TokenOutcome.Malformed -> SpotifyTokenResult.Malformed
    }

    private suspend fun persist(token: TokenResponse, previousRefresh: String?, grantedScopes: String) {
        // The only one that cannot be asked for again.
        val nextRefresh = token.refreshToken?.takeIf { it.isNotBlank() } ?: previousRefresh
        nextRefresh?.let { store.putString(KEY_REFRESH, it) }
        store.putString(KEY_ACCESS, token.accessToken)
        store.putString(KEY_EXPIRY, (clock() + token.expiresIn * 1000L).toString())
        store.putString(KEY_SCOPES, grantedScopes)
    }

    private suspend fun wipeTokens() {
        store.remove(KEY_ACCESS)
        store.remove(KEY_REFRESH)
        store.remove(KEY_EXPIRY)
        store.remove(KEY_SCOPES)
    }

    private suspend fun postToken(form: FormBody): TokenOutcome = withContext(Dispatchers.IO) {
        val request = Request.Builder().url("$accountsBaseUrl/api/token").post(form).build()
        try {
            client.newCall(request).execute().use { resp ->
                val body = resp.body.string()
                if (!resp.isSuccessful) {
                    val retryAfter = resp.header("Retry-After")?.trim()?.toLongOrNull()
                    return@use TokenOutcome.Rejected(resp.code, retryAfter)
                }
                runCatching { json.decodeFromString<TokenResponse>(body) }
                    .getOrNull()
                    ?.takeIf { it.accessToken.isNotBlank() }
                    ?.let(TokenOutcome::Ok)
                    ?: TokenOutcome.Malformed("Malformed token response")
            }
        } catch (e: IOException) {
            TokenOutcome.NetworkFailure(e.message ?: "Network error")
        }
    }

    private fun rejected(reason: String, wasPending: Boolean): SpotifyCallbackResult {
        if (wasPending) _state.value = SpotifyAuthState.Failed(reason)
        return SpotifyCallbackResult.Rejected(reason)
    }

    private fun failed(message: String): SpotifyCallbackResult {
        _state.value = SpotifyAuthState.Failed(message)
        return SpotifyCallbackResult.Failed(message)
    }

    private fun parseCallback(raw: String): Map<String, String>? {
        val uri = runCatching { URI(raw) }.getOrNull() ?: return null
        if (uri.scheme != CALLBACK_SCHEME || uri.host != CALLBACK_HOST) return null
        return uri.rawQuery.orEmpty().split('&').filter { it.isNotEmpty() }.associate { pair ->
            val idx = pair.indexOf('=')
            val k = if (idx < 0) pair else pair.substring(0, idx)
            val v = if (idx < 0) "" else pair.substring(idx + 1)
            URLDecoder.decode(k, "UTF-8") to URLDecoder.decode(v, "UTF-8")
        }
    }

    companion object {
        const val DEFAULT_ACCOUNTS_URL = "https://accounts.spotify.com"
        const val CALLBACK_SCHEME = com.onyxlens.helix.BuildConfig.APPLICATION_ID
        const val CALLBACK_HOST = "spotify-callback"
        const val REDIRECT_URI = "$CALLBACK_SCHEME://$CALLBACK_HOST"
        const val NOT_CONFIGURED = "Spotify not configured"
        val SCOPES = listOf(
            "playlist-read-private",
            "playlist-read-collaborative",
            "user-library-read",
            "user-library-modify",
            "user-read-playback-state",
            "user-modify-playback-state",
            "user-read-currently-playing",
        )
        const val KEY_VERIFIER = "spotify.pkce.verifier"
        const val KEY_PENDING_STATE = "spotify.pkce.state"
        const val KEY_ACCESS = "spotify.token.access"
        const val KEY_REFRESH = "spotify.token.refresh"
        const val KEY_EXPIRY = "spotify.token.expiry_ms"
        const val KEY_SCOPES = "spotify.token.scopes"
        private const val EXPIRY_SKEW_MS = 60_000L
        private const val HTTP_BAD_REQUEST = 400
        private const val HTTP_UNAUTHORIZED = 401
        private const val HTTP_TOO_MANY_REQUESTS = 429

        internal fun hasRequiredScopes(grantedRaw: String?): Boolean {
            val granted = grantedRaw?.split(' ')?.filter { it.isNotBlank() }?.toSet() ?: return false
            return SCOPES.all { it in granted }
        }
    }
}
