package com.onyxlens.helix.spotify

import com.onyxlens.helix.spotify.SpotifyAuthService.Companion.KEY_REFRESH
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

private const val TOKEN = "POST ${FakeSpotify.TOKEN}"
private const val TWO_HOURS_MS = 7_200_000L

/** Spotify gives a new refresh token with each renewal and drops the old one, so an answer must never get lost. */
class SpotifyRenewTest {
    /** One answer to a renewal, and what has to be stored after it. */
    private class Case(val answer: () -> MockResponse, val refresh: String?, val state: SpotifyAuthState)

    private val spotify = FakeSpotify()
    private lateinit var server: MockWebServer
    private var nowMs = 0L

    private val cases = listOf(
        Case({ MockResponse().setBody(tokenJson("b", refresh = "refresh-2")) }, "refresh-2", SpotifyAuthState.SignedIn),
        Case({ MockResponse().setBody(tokenJson("b", refresh = null)) }, "refresh-1", SpotifyAuthState.SignedIn),
        Case({ status(400).setBody("""{"error":"invalid_grant"}""") }, null, SpotifyAuthState.SignedOut),
        Case({ status(429) }, "refresh-1", SpotifyAuthState.SignedIn),
        Case({ status(503) }, "refresh-1", SpotifyAuthState.SignedIn),
        Case({ MockResponse().setBody("not json") }, "refresh-1", SpotifyAuthState.SignedIn),
        Case(
            { MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST) },
            "refresh-1",
            SpotifyAuthState.SignedIn,
        ),
    )

    @Before
    fun setUp() {
        server = MockWebServer().also {
            it.dispatcher = spotify
            it.start()
        }
    }

    @After
    fun tearDown() = server.shutdown()

    /** Signed in, with an access token that is too old. */
    private suspend fun CoroutineScope.expired(): TestEnv {
        spotify.answers.remove(TOKEN)
        val env = TestEnv(server, this, clock = { nowMs })
        env.signInVia()
        nowMs += TWO_HOURS_MS
        spotify.asked.clear()
        return env
    }

    @Test
    fun eachAnswer_isStored_alsoWhenNobodyWaitsForItAnyMore() = runBlocking {
        for (leaves in listOf(false, true)) cases.forEachIndexed { index, case ->
            val env = expired()
            spotify.answers[TOKEN] = { case.answer().setHeadersDelay(200, TimeUnit.MILLISECONDS) }
            val asking = launch(Dispatchers.Default) { env.auth.accessToken() }
            if (leaves) {
                while (spotify.timesAsked(TOKEN) == 0) letAnswersArrive(5)
                asking.cancelAndJoin()
            } else {
                asking.join()
            }
            assertEquals("case $index, leaves $leaves", case.refresh, env.store.getString(KEY_REFRESH))
            assertEquals("case $index, leaves $leaves", case.state, env.auth.state.value)
        }
    }

    @Test
    fun manyCallsAtOnce_renewOnce() = runBlocking {
        val env = expired()
        spotify.answers[TOKEN] = { MockResponse().setBody(tokenJson("b", refresh = "refresh-2")) }
        val tokens = List(5) { async(Dispatchers.Default) { env.auth.accessToken() } }.awaitAll()
        assertEquals(setOf<String?>("b"), tokens.toSet())
        assertEquals(1, spotify.timesAsked(TOKEN))
    }

    @Test
    fun aSignOutDuringARenewal_isTheLastWord() = runBlocking {
        val env = expired()
        val answer = MockResponse().setBody(tokenJson("b", refresh = "refresh-2"))
        spotify.answers[TOKEN] = { answer.setHeadersDelay(200, TimeUnit.MILLISECONDS) }
        val asking = launch(Dispatchers.Default) { env.auth.accessToken() }
        while (spotify.timesAsked(TOKEN) == 0) letAnswersArrive(5)
        env.auth.signOut()
        asking.join()
        assertEquals(null, env.store.getString(KEY_REFRESH))
        assertEquals(SpotifyAuthState.SignedOut, env.auth.state.value)
    }
}
