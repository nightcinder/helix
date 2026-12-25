package com.onyxlens.helix.spotify

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SpotifyAutoPauseTest {
    private lateinit var server: MockWebServer
    private val models = mutableListOf<SpotifyViewModel>()

    @Before
    fun setUp() {
        server = MockWebServer().also { it.start() }
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        server.shutdown()
        stopAll(models)
        Dispatchers.resetMain()
    }

    private class FakePreferencesStore(initial: Boolean = true) : SpotifyPreferencesStore {
        var stored: Boolean = initial
        override suspend fun readPauseOnVideoStart(): Boolean = stored
        override suspend fun writePauseOnVideoStart(enabled: Boolean) {
            stored = enabled
        }
    }

    private suspend fun await(vm: SpotifyViewModel, predicate: (SpotifyUiState) -> Boolean) {
        withContext(Dispatchers.Default) { withTimeout(5_000) { vm.uiState.first(predicate) } }
    }

    @Test
    fun shouldAutoPauseSpotifyOnlyTriggersOnVideoStartWhenEnabled() {
        assertTrue(shouldAutoPauseSpotify(wasVideoActive = false, isVideoActive = true, pauseOnVideoStart = true))
        assertFalse(shouldAutoPauseSpotify(wasVideoActive = true, isVideoActive = true, pauseOnVideoStart = true))
        assertFalse(shouldAutoPauseSpotify(wasVideoActive = true, isVideoActive = false, pauseOnVideoStart = true))
        assertFalse(shouldAutoPauseSpotify(wasVideoActive = false, isVideoActive = false, pauseOnVideoStart = true))
        assertFalse(shouldAutoPauseSpotify(wasVideoActive = false, isVideoActive = true, pauseOnVideoStart = false))
    }

    @Test
    fun localSpotifyPlayerPauseIfPlayingOnlyPausesActivePlayingSession() {
        val playing = LocalSpotifyPlayerTest.FakeSession(playing = true)
        val localPlaying = LocalSpotifyPlayer(LocalSpotifyPlayerTest.FakeSource(session = playing))
        assertTrue(localPlaying.pauseIfPlaying())
        assertEquals(listOf("pause"), playing.calls)

        val paused = LocalSpotifyPlayerTest.FakeSession(playing = false)
        val localPaused = LocalSpotifyPlayer(LocalSpotifyPlayerTest.FakeSource(session = paused))
        assertFalse(localPaused.pauseIfPlaying())
        assertTrue(paused.calls.isEmpty())

        val unavailable = LocalSpotifyPlayer(LocalSpotifyPlayerTest.FakeSource(access = false))
        assertFalse(unavailable.pauseIfPlaying())
    }

    @Test
    fun viewModelPausesLocalSessionAndRespectsDisabledPreference() = runTest {
        val env = TestEnv(server, this, clientId = "")
        val prefs = FakePreferencesStore(initial = true)
        val session = LocalSpotifyPlayerTest.FakeSession(playing = true)
        val local = LocalSpotifyPlayer(LocalSpotifyPlayerTest.FakeSource(session = session))
        val vm = SpotifyViewModel(env.auth, env.api, local, env.config, prefs).also(models::add)

        vm.pauseIfPlaying()
        assertEquals(listOf("pause"), session.calls)

        vm.setPauseOnVideoStart(false)
        await(vm) { !it.pauseOnVideoStart }
        assertFalse(prefs.stored)

        vm.pauseIfPlaying()
        assertEquals(listOf("pause"), session.calls)
    }

    @Test
    fun viewModelFallsBackToWebApiPauseWhenLocalUnavailableAndSignedInPlaying() = runTest {
        val env = TestEnv(server, this)
        server.enqueue(MockResponse().setBody(tokenJson("a")))
        env.signInVia()
        server.enqueueInitialBrowse(
            nowPlayingBody = """{"is_playing":true,"progress_ms":10000,"currently_playing_type":"track","item":{"id":"t1","type":"track","name":"Genesis","uri":"spotify:track:t1","duration_ms":200000,"artists":[{"name":"Justice"}]}}""",
            likedBody = """{"items":[{"track":{"id":"t1","name":"Genesis","uri":"spotify:track:t1","artists":[{"name":"Justice"}]}}]}""",
        )

        val prefs = FakePreferencesStore(initial = true)
        val vm = SpotifyViewModel(
            env.auth,
            env.api,
            LocalSpotifyPlayer(LocalSpotifyPlayerTest.FakeSource(access = false)),
            env.config,
            prefs,
        ).also(models::add)
        await(vm) { !it.isLoading && it.nowPlaying?.isPlaying == true }

        val requestsBefore = server.requestCount
        server.enqueue(MockResponse().setResponseCode(204))
        server.enqueue(MockResponse().setResponseCode(204))

        vm.pauseIfPlaying()
        await(vm) { it.nowPlaying == null }

        repeat(requestsBefore) { server.takeRequest() }
        val newRequests = (0 until (server.requestCount - requestsBefore)).map { server.takeRequest() }
        assertTrue(newRequests.any { it.method == "PUT" && it.path == "/v1/me/player/pause" })
    }
    @Test
    fun viewModelDoesNotFallbackToWebApiWhenLocalSessionIsActiveButPaused() = runTest {
        val env = TestEnv(server, this)
        server.enqueue(MockResponse().setBody(tokenJson("a")))
        env.signInVia()
        server.enqueueInitialBrowse(
            nowPlayingBody = """{"is_playing":true,"progress_ms":10000,"currently_playing_type":"track","item":{"id":"t1","type":"track","name":"Genesis","uri":"spotify:track:t1","duration_ms":200000,"artists":[{"name":"Justice"}]}}""",
            likedBody = """{"items":[{"track":{"id":"t1","name":"Genesis","uri":"spotify:track:t1","artists":[{"name":"Justice"}]}}]}""",
        )

        val pausedSession = LocalSpotifyPlayerTest.FakeSession(playing = false)
        val local = LocalSpotifyPlayer(LocalSpotifyPlayerTest.FakeSource(session = pausedSession))
        val vm = SpotifyViewModel(env.auth, env.api, local, env.config, FakePreferencesStore(initial = true))
            .also(models::add)
        await(vm) { !it.isLoading && it.nowPlaying?.isPlaying == true }

        val requestsBefore = server.requestCount
        vm.pauseIfPlaying()

        assertTrue(pausedSession.calls.isEmpty())
        assertEquals(requestsBefore, server.requestCount)
    }
}
