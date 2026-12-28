package com.onyxlens.helix.spotify

import com.onyxlens.helix.auth.CryptoStore
import com.onyxlens.helix.auth.InMemoryCryptoStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

private const val TOKEN_KEY = "POST ${FakeSpotify.TOKEN}"
private const val TWO_HOURS_MS = 7_200_000L

/** State/event matrix for Part 2: Spotify sign-in, token renewal, refusal, cancel, sign-out, concurrency. */
class SpotifyAuthMatrixTest {

    private val spotify = FakeSpotify()
    private lateinit var server: MockWebServer
    private var nowMs = 1_000_000L

    @Before
    fun setUp() {
        server = MockWebServer().also {
            it.dispatcher = spotify
            it.start()
        }
    }

    @After
    fun tearDown() = server.shutdown()

    private class HookedStore(
        private val delegate: CryptoStore = InMemoryCryptoStore(),
        private val onGet: suspend (String) -> Unit = {},
        private val onRemove: suspend (String) -> Unit = {},
    ) : CryptoStore {
        override suspend fun getString(key: String): String? {
            onGet(key)
            return delegate.getString(key)
        }

        override suspend fun putString(key: String, value: String) = delegate.putString(key, value)

        override suspend fun remove(key: String) {
            onRemove(key)
            delegate.remove(key)
        }

        override suspend fun clear() = delegate.clear()
        override suspend fun keys(): Set<String> = delegate.keys()
    }

    @Test
    fun authCallbackErrorAndEdgeOutcomes_table() = runBlocking {
        val cases = listOf(
            "missing_code" to { state: String -> "${SpotifyAuthService.REDIRECT_URI}?state=$state" },
            "state_mismatch" to { _: String -> "${SpotifyAuthService.REDIRECT_URI}?code=c&state=wrong" },
            "denied" to { state: String -> "${SpotifyAuthService.REDIRECT_URI}?error=access_denied&state=$state" },
            "unrecognised" to { _: String -> "https://example.com/not-a-callback" },
        )
        for ((name, buildUri) in cases) {
            val env = TestEnv(server, this, clock = { nowMs })
            val url = env.auth.beginAuthorization().getOrThrow()
            assertEquals(SpotifyAuthState.Authorizing, env.auth.state.value)
            val state = url.substringAfter("state=").substringBefore('&')
            val res = env.auth.handleCallback(buildUri(state))
            when (name) {
                "denied" -> {
                    assertEquals(SpotifyCallbackResult.Denied("access_denied"), res)
                    assertEquals(SpotifyAuthState.SignedOut, env.auth.state.value)
                }
                "unrecognised" -> {
                    assertTrue(name, res is SpotifyCallbackResult.Rejected)
                    assertEquals(name, SpotifyAuthState.Authorizing, env.auth.state.value)
                }
                else -> {
                    assertTrue(name, res is SpotifyCallbackResult.Rejected)
                    assertTrue(name, env.auth.state.value is SpotifyAuthState.Failed)
                }
            }
            assertNull(name, env.store.getString(SpotifyAuthService.KEY_REFRESH))
        }
    }

    @Test
    fun callbackTokenExchangeFailures_leaveNoTokensAndSetFailed() = runBlocking {
        val answers = listOf<() -> MockResponse>(
            { status(400) },
            { status(500) },
            { MockResponse().setBody("not json") },
            { MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST) },
            { MockResponse().setBody(tokenJson("a", scope = "playlist-read-private")) },
        )
        answers.forEachIndexed { idx, answer ->
            spotify.answers[TOKEN_KEY] = answer
            val env = TestEnv(server, this, clock = { nowMs })
            val res = env.signInVia()
            assertTrue("case $idx: $res", res is SpotifyCallbackResult.Failed)
            assertTrue("case $idx", env.auth.state.value is SpotifyAuthState.Failed)
            assertNull("case $idx", env.store.getString(SpotifyAuthService.KEY_ACCESS))
            assertNull("case $idx", env.store.getString(SpotifyAuthService.KEY_REFRESH))
        }
    }

    @Test
    fun concurrent401s_refreshOnceAndPreserveRotatedRefreshToken() = runBlocking {
        val env = TestEnv(server, this, clock = { nowMs })
        spotify.answers[TOKEN_KEY] = { MockResponse().setBody(tokenJson("access-1", refresh = "refresh-1")) }
        assertEquals(SpotifyCallbackResult.SignedIn, env.signInVia())
        spotify.asked.clear()

        spotify.requestAnswers[FakeSpotify.PLAYLISTS] = { request ->
            // Only the old access token is refused, so a call that starts after the refresh still succeeds.
            if (request.getHeader("Authorization") == "Bearer access-1") {
                status(401)
            } else {
                MockResponse().setBody("""{"items":[]}""")
            }
        }
        spotify.answers[TOKEN_KEY] = {
            MockResponse()
                .setBody(tokenJson("access-2", refresh = "refresh-2"))
                .setHeadersDelay(150, TimeUnit.MILLISECONDS)
        }
        val results = List(2) { async(Dispatchers.Default) { env.api.playlists() } }.awaitAll()
        assertTrue(results.all { it.isSuccess })
        assertEquals(1, spotify.timesAsked(TOKEN_KEY))
        assertEquals("refresh-2", env.store.getString(SpotifyAuthService.KEY_REFRESH))
        assertEquals("access-2", env.store.getString(SpotifyAuthService.KEY_ACCESS))
    }

    @Test
    fun cancelledRenewal_stillPersistsNewRefreshToken_forWaitingCaller() = runBlocking {
        val env = TestEnv(server, this, clock = { nowMs })
        spotify.answers[TOKEN_KEY] = { MockResponse().setBody(tokenJson("access-1", refresh = "refresh-1")) }
        env.signInVia()
        nowMs += TWO_HOURS_MS
        spotify.asked.clear()

        spotify.answers[TOKEN_KEY] = {
            MockResponse()
                .setBody(tokenJson("access-2", refresh = "refresh-2"))
                .setHeadersDelay(250, TimeUnit.MILLISECONDS)
        }
        val first = launch(Dispatchers.Default) { env.auth.accessToken() }
        while (spotify.timesAsked(TOKEN_KEY) == 0) letAnswersArrive(5)
        val second = async(Dispatchers.Default) { env.auth.accessToken() }
        first.cancelAndJoin()
        assertEquals("access-2", second.await())
        assertEquals("refresh-2", env.store.getString(SpotifyAuthService.KEY_REFRESH))
        assertEquals(1, spotify.timesAsked(TOKEN_KEY))
    }

    @Test
    fun underScopedRefreshAndMissingRefresh_bothWipeAndSignOut() = runBlocking {
        // Under-scoped 200 refresh.
        val env1 = TestEnv(server, this, clock = { nowMs })
        spotify.answers[TOKEN_KEY] = { MockResponse().setBody(tokenJson("a1", refresh = "r1")) }
        env1.signInVia()
        nowMs += TWO_HOURS_MS
        spotify.answers[TOKEN_KEY] = {
            MockResponse().setBody(tokenJson("a2", refresh = "r2", scope = "user-library-read"))
        }
        assertNull(env1.auth.accessToken())
        assertEquals(SpotifyAuthState.SignedOut, env1.auth.state.value)
        assertNull(env1.store.getString(SpotifyAuthService.KEY_REFRESH))

        // Expired access token with missing refresh token.
        val env2 = TestEnv(server, this, clock = { nowMs })
        env2.store.putString(SpotifyAuthService.KEY_ACCESS, "stale")
        env2.store.putString(SpotifyAuthService.KEY_EXPIRY, "0")
        env2.store.putString(SpotifyAuthService.KEY_SCOPES, SpotifyAuthService.SCOPES.joinToString(" "))
        env2.auth.refreshState()
        assertEquals(SpotifyAuthState.SignedIn, env2.auth.state.value)
        assertNull(env2.auth.accessToken())
        assertEquals(SpotifyAuthState.SignedOut, env2.auth.state.value)
        assertNull(env2.store.getString(SpotifyAuthService.KEY_ACCESS))
    }

    @Test
    fun revokedRefreshOn401_wipesOnce_andSecond401DoesNotRetryToken() = runBlocking {
        val env = TestEnv(server, this, clock = { nowMs })
        spotify.answers[TOKEN_KEY] = { MockResponse().setBody(tokenJson("access-1", refresh = "refresh-1")) }
        env.signInVia()
        spotify.asked.clear()
        spotify.answers[TOKEN_KEY] = {
            status(400).setBody("""{"error":"invalid_grant"}""").setHeadersDelay(150, TimeUnit.MILLISECONDS)
        }
        val tokens = List(2) { async(Dispatchers.Default) { env.auth.refreshAfterUnauthorized("access-1") } }.awaitAll()
        assertEquals(listOf(null, null), tokens)
        assertEquals(1, spotify.timesAsked(TOKEN_KEY))
        assertEquals(SpotifyAuthState.SignedOut, env.auth.state.value)
    }

    @Test
    fun signOutOutsideLock_doesNotOverwriteConcurrentSignIn() = runBlocking {
        val atVerifierRemove = CompletableDeferred<Unit>()
        val resumeSignOut = CompletableDeferred<Unit>()
        val store = HookedStore(
            onRemove = { key ->
                if (key == SpotifyAuthService.KEY_VERIFIER && !atVerifierRemove.isCompleted) {
                    atVerifierRemove.complete(Unit)
                    resumeSignOut.await()
                }
            },
        )
        val config = SpotifyClientConfig("abcdef0123456789abcdef0123456789", store)
        val auth = SpotifyAuthService(OkHttpClient(), store, config, this, server.baseUrl(), clock = { nowMs })
        spotify.answers[TOKEN_KEY] = { MockResponse().setBody(tokenJson("a1", refresh = "r1")) }
        auth.beginAuthorization().getOrThrow()

        val signingOut = launch(Dispatchers.Default) { auth.signOut() }
        atVerifierRemove.await()
        // New sign-in starts while signOut is mid-flight; it must serialize behind signOut and finish SignedIn.
        val signIn = async(Dispatchers.Default) {
            val url = auth.beginAuthorization().getOrThrow()
            val state = url.substringAfter("state=").substringBefore('&')
            auth.handleCallback("${SpotifyAuthService.REDIRECT_URI}?code=c&state=$state")
        }
        letAnswersArrive(50)
        resumeSignOut.complete(Unit)
        signingOut.join()
        assertEquals(SpotifyCallbackResult.SignedIn, signIn.await())
        assertEquals(SpotifyAuthState.SignedIn, auth.state.value)
        assertEquals("r1", store.getString(SpotifyAuthService.KEY_REFRESH))
    }

    @Test
    fun concurrentDuplicateCallbacks_doNotClobberSignedInWithFailed() = runBlocking {
        val reads = AtomicInteger(0)
        val store = HookedStore(
            onGet = { key ->
                if (key == SpotifyAuthService.KEY_VERIFIER) {
                    reads.incrementAndGet()
                    letAnswersArrive(50)
                }
            },
        )
        val config = SpotifyClientConfig("abcdef0123456789abcdef0123456789", store)
        val auth = SpotifyAuthService(OkHttpClient(), store, config, this, server.baseUrl(), clock = { nowMs })
        val tokenCalls = AtomicInteger(0)
        spotify.answers[TOKEN_KEY] = {
            if (tokenCalls.getAndIncrement() == 0) MockResponse().setBody(tokenJson("a1", refresh = "r1"))
            else status(400)
        }
        val url = auth.beginAuthorization().getOrThrow()
        val state = url.substringAfter("state=").substringBefore('&')
        val cb = "${SpotifyAuthService.REDIRECT_URI}?code=once&state=$state"

        val results = List(2) { async(Dispatchers.Default) { auth.handleCallback(cb) } }.awaitAll()
        assertTrue("$results", results.any { it == SpotifyCallbackResult.SignedIn })
        assertEquals(SpotifyAuthState.SignedIn, auth.state.value)
        assertEquals(1, tokenCalls.get())
    }

    @Test
    fun blankRefreshTokenInRenewal_keepsPreviousRefreshToken() = runBlocking {
        val env = TestEnv(server, this, clock = { nowMs })
        spotify.answers[TOKEN_KEY] = { MockResponse().setBody(tokenJson("a1", refresh = "refresh-1")) }
        env.signInVia()
        nowMs += TWO_HOURS_MS
        spotify.answers[TOKEN_KEY] = { MockResponse().setBody(tokenJson("a2", refresh = "")) }
        assertEquals("a2", env.auth.accessToken())
        assertEquals("refresh-1", env.store.getString(SpotifyAuthService.KEY_REFRESH))
    }

    @Test
    fun transientRefreshErrorOn401_isNotMappedToUnauthorized() = runBlocking {
        val env = TestEnv(server, this, clock = { nowMs })
        spotify.answers[TOKEN_KEY] = { MockResponse().setBody(tokenJson("a1", refresh = "refresh-1")) }
        env.signInVia()
        spotify.answers[FakeSpotify.PLAYLISTS] = { status(401) }
        spotify.answers[TOKEN_KEY] = { status(503) }
        val err = env.api.playlists().exceptionOrNull()
        assertFalse("503 on refresh must not become Unauthorized: $err", err is SpotifyApiException.Unauthorized)
        assertTrue("Expected Http(503), got $err", err is SpotifyApiException.Http && err.code == 503)
        assertEquals(SpotifyAuthState.SignedIn, env.auth.state.value)
    }

    @Test
    fun rateLimitDuringRenewal_blocksCallsUntilWaitEnds_andKeepsSignIn() = runBlocking {
        val env = TestEnv(server, this, clock = { nowMs })
        spotify.answers[TOKEN_KEY] = { MockResponse().setBody(tokenJson("a1", refresh = "refresh-1")) }
        env.signInVia()
        nowMs += TWO_HOURS_MS
        spotify.asked.clear()

        spotify.answers[TOKEN_KEY] = { status(429).addHeader("Retry-After", "12") }
        val err = env.api.playlists().exceptionOrNull()
        assertTrue("Expected RateLimited, got $err", err is SpotifyApiException.RateLimited)
        assertEquals(12L, (err as SpotifyApiException.RateLimited).retryAfterSeconds)
        assertEquals(SpotifyAuthState.SignedIn, env.auth.state.value)
        assertEquals("refresh-1", env.store.getString(SpotifyAuthService.KEY_REFRESH))

        // While the wait lasts, nothing is sent to Spotify.
        spotify.asked.clear()
        val blocked = env.api.savedAlbums().exceptionOrNull()
        assertTrue("Expected blocked RateLimited, got $blocked", blocked is SpotifyApiException.RateLimited)
        assertEquals(emptyList<String>(), spotify.asked.toList())

        // Once the wait ends, renewal succeeds with the preserved refresh token.
        env.steadyMs.addAndGet(12_000)
        spotify.answers[TOKEN_KEY] = { MockResponse().setBody(tokenJson("a2", refresh = "refresh-2")) }
        assertTrue(env.api.playlists().isSuccess)
        assertEquals("refresh-2", env.store.getString(SpotifyAuthService.KEY_REFRESH))
    }

    @Test
    fun unrecognisedUri_doesNotCancelPendingAuthorization() = runBlocking {
        val env = TestEnv(server, this, clock = { nowMs })
        spotify.answers[TOKEN_KEY] = { MockResponse().setBody(tokenJson("a1", refresh = "r1")) }
        val url = env.auth.beginAuthorization().getOrThrow()
        val state = url.substringAfter("state=").substringBefore('&')
        assertTrue(env.auth.handleCallback("https://example.com/unrelated") is SpotifyCallbackResult.Rejected)
        assertEquals(
            SpotifyCallbackResult.SignedIn,
            env.auth.handleCallback("${SpotifyAuthService.REDIRECT_URI}?code=ok&state=$state"),
        )
    }
}
