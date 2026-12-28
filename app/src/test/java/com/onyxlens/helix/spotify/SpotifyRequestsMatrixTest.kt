package com.onyxlens.helix.spotify

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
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

private const val LIBRARY_KEY = "PUT /v1/me/library"
private const val QUEUE_ADD_KEY = "POST /v1/me/player/queue"
private const val PLAYLIST_ITEMS_KEY = "GET /v1/playlists/p1/items"
private const val ALBUM_TRACKS_KEY = "GET /v1/albums/a1/tracks"
private const val SEEK_KEY = "PUT /v1/me/player/seek"
private const val NEXT_KEY = "POST /v1/me/player/next"
private const val PREV_KEY = "POST /v1/me/player/previous"
private const val LATE_MS = 400L

/** State/event matrix for Part 3: every Spotify request vs 429, 404, 403, network, double press, stale answers. */
@OptIn(ExperimentalCoroutinesApi::class)
class SpotifyRequestsMatrixTest {

    private val spotify = FakeSpotify()
    private lateinit var server: MockWebServer
    private lateinit var env: TestEnv
    private val models = mutableListOf<SpotifyViewModel>()
    private val track = SpotifyTrack("t1", "Song 1", "Artist", "spotify:track:t1", durationMs = 200_000)
    private val playlist = SpotifyPlaylist("p1", "Mix", "spotify:playlist:p1", trackCount = 1)
    private val album = SpotifyAlbum("a1", "Disc", "Artist", "spotify:album:a1", trackCount = 1)

    @Before
    fun setUp() {
        server = MockWebServer().also {
            it.dispatcher = spotify
            it.start()
        }
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        server.shutdown()
        stopAll(models)
        Dispatchers.resetMain()
    }

    private suspend fun TestScope.signedIn(): SpotifyViewModel {
        env = TestEnv(server, this)
        env.signInVia()
        val player = LocalSpotifyPlayer(LocalSpotifyPlayerTest.FakeSource(access = false))
        val vm = SpotifyViewModel(env.auth, env.api, player, env.config)
        models += vm
        vm.await { it.isSignedIn && !it.isLoading }
        return vm
    }

    private data class RequestCase(
        val name: String,
        val endpoint: String,
        val playerCommand: Boolean,
        val trigger: (SpotifyViewModel) -> Unit,
    )

    @Test
    fun everyRequest_maps403_404_429_andNetwork_withDistinctMessages() = runTest {
        val requests = listOf(
            RequestCase("playTrack", FakeSpotify.PLAY, true) { it.playTrack(track) },
            RequestCase("playPlaylist", FakeSpotify.PLAY, true) { it.playPlaylist(playlist) },
            RequestCase("playAlbum", FakeSpotify.PLAY, true) { it.playAlbum(album) },
            RequestCase("skipNext", NEXT_KEY, true) { it.skipNext() },
            RequestCase("skipPrev", PREV_KEY, true) { it.skipPrevious() },
            RequestCase("seekTo", SEEK_KEY, true) { it.seekTo(12_000) },
            RequestCase("addToQueue", QUEUE_ADD_KEY, true) { it.addToQueue(track) },
            RequestCase("toggleLike", LIBRARY_KEY, false) { it.toggleLike(track) },
            RequestCase("openPlaylist", PLAYLIST_ITEMS_KEY, false) { it.openPlaylist(playlist) },
            RequestCase("openAlbum", ALBUM_TRACKS_KEY, false) { it.openAlbum(album) },
            RequestCase("search", FakeSpotify.SEARCH, false) {
                it.updateSearchQuery("jazz")
                it.submitSearch()
            },
            RequestCase("refreshQueue", FakeSpotify.QUEUE, false) { it.refreshQueue() },
        )
        val errors = listOf(
            "403" to { status(403) },
            "404" to { status(404) },
            "429" to { status(429).addHeader("Retry-After", "8") },
            "net" to { MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST) },
        )
        val vm = signedIn()
        for (req in requests) for ((kind, reply) in errors) {
            if (req.name == "refreshQueue" && kind == "404") continue // 404 on queue means empty queue, not an error.
            spotify.answers[req.endpoint] = reply
            req.trigger(vm)
            vm.await { it.message != null }
            val msg = checkNotNull(vm.uiState.value.message)
            when (kind) {
                "403" -> assertEquals("${req.name} 403", req.playerCommand, "Premium" in msg)
                "404" -> {
                    val expected = if (req.playerCommand) {
                        SpotifyViewModel.NO_ACTIVE_LOCAL_PLAYER
                    } else {
                        "Spotify does not have this any more."
                    }
                    assertEquals("${req.name} 404", expected, msg)
                }
                "429" -> {
                    assertTrue("${req.name} 429", vm.uiState.value.mustWait)
                    env.steadyMs.addAndGet(9_000)
                }
                "net" -> assertEquals("${req.name} net", "Spotify did not answer. Check the connection.", msg)
            }
            assertTrue("${req.name} $kind retry", vm.uiState.value.canRetry)
            spotify.answers.remove(req.endpoint)
            vm.dismissMessage()
        }
    }

    @Test
    fun toggleLike_doublePressWhileInFlight_sendsOnce() = runTest {
        val vm = signedIn()
        spotify.answers[LIBRARY_KEY] = { status(200).setHeadersDelay(LATE_MS, TimeUnit.MILLISECONDS) }
        spotify.asked.clear()
        vm.toggleLike(track)
        vm.toggleLike(track)
        vm.await { track.uri in it.likedTrackUris }
        letAnswersArrive(200)
        assertEquals(1, spotify.timesAsked(LIBRARY_KEY))
    }

    @Test
    fun queue404_onRefreshQueue_clearsQueueWithoutError() = runTest {
        spotify.answers[FakeSpotify.QUEUE] = {
            MockResponse().setBody("""{"currently_playing":null,"queue":[${trackJson("t1")}]}""")
        }
        val vm = signedIn()
        assertEquals(1, vm.uiState.value.queue.size)
        spotify.answers[FakeSpotify.QUEUE] = { status(404) }
        vm.refreshQueue()
        vm.await { !it.isQueueLoading && it.queue.isEmpty() }
        assertNull(vm.uiState.value.message)
        assertFalse(SpotifyList.QUEUE in vm.uiState.value.failedLists)
    }

    @Test
    fun successfulPlaylistOpenAndQueueRefresh_clearEarlierErrorNotice() = runTest {
        val vm = signedIn()
        spotify.answers[FakeSpotify.PLAY] = { status(502) }
        vm.playTrack(track)
        vm.await { it.message != null }

        spotify.answers[PLAYLIST_ITEMS_KEY] = { MockResponse().setBody("""{"items":[{"item":${trackJson("t1")}}]}""") }
        vm.openPlaylist(playlist)
        vm.await { it.openCollection?.tracks?.size == 1 }
        assertNull("Opening playlist should clear older error notice", vm.uiState.value.message)
    }

    @Test
    fun loadBrowse_onQueue404_clearsStaleQueue() = runTest {
        spotify.answers[FakeSpotify.QUEUE] = {
            MockResponse().setBody("""{"currently_playing":null,"queue":[${trackJson("t1")}]}""")
        }
        val vm = signedIn()
        assertEquals(1, vm.uiState.value.queue.size)

        spotify.answers[FakeSpotify.QUEUE] = { status(404) }
        vm.loadBrowse()
        vm.await { it.isLoading }
        vm.await { !it.isLoading }
        assertTrue("Stale queue should clear on 404: ${vm.uiState.value.queue}", vm.uiState.value.queue.isEmpty())
    }

    @Test
    fun lateQueueResponse_doesNotResurrectClearedNowPlaying() = runTest {
        val vm = signedIn()
        spotify.answers[FakeSpotify.QUEUE] = {
            MockResponse()
                .setBody("""{"currently_playing":${trackJson("t1")},"queue":[]}""")
                .setHeadersDelay(LATE_MS, TimeUnit.MILLISECONDS)
        }
        spotify.answers[FakeSpotify.PLAYING] = { status(204) }

        vm.refreshQueue()
        letAnswersArrive(50)
        // Playback stopped (204) after queue request was sent.
        vm.loadBrowse()
        vm.await { !it.isLoading }
        letAnswersArrive(500)
        assertNull("Late queue response must not resurrect stopped track", vm.uiState.value.nowPlaying)
    }

    @Test
    fun failedSeek_withAPollOnItsWay_revertsAndTheLatePollDoesNotOverwrite() = runTest {
        spotify.answers[FakeSpotify.PLAYING] = { playingJson("t1", playing = true, progressMs = 10_000) }
        val vm = signedIn()
        assertEquals(10_000L, vm.uiState.value.nowPlaying?.progressMs)

        spotify.answers[FakeSpotify.PLAYING] = {
            playingJson("t1", playing = true, progressMs = 11_000)
                .setHeadersDelay(LATE_MS, TimeUnit.MILLISECONDS)
        }
        spotify.asked.clear()
        vm.loadBrowse()
        while (FakeSpotify.PLAYING !in spotify.asked) letAnswersArrive(5)

        spotify.answers[SEEK_KEY] = { status(403) }
        vm.seekTo(90_000)
        vm.await { it.message != null }
        assertEquals("the origin is back", 10_000L, vm.uiState.value.nowPlaying?.progressMs)
        letAnswersArrive(800)
        assertEquals("the late poll leaves the position alone", 10_000L, vm.uiState.value.nowPlaying?.progressMs)
    }

    @Test
    fun failedSeek_revertsOptimisticProgress() = runTest {
        spotify.answers[FakeSpotify.PLAYING] = { playingJson("t1", playing = true, progressMs = 10_000) }
        val vm = signedIn()
        assertEquals(10_000L, vm.uiState.value.nowPlaying?.progressMs)

        spotify.answers[SEEK_KEY] = { status(403) }
        vm.seekTo(90_000)
        vm.await { it.message != null }
        assertEquals(10_000L, vm.uiState.value.nowPlaying?.progressMs)
    }

    @Test
    fun doublePressAddToQueue_sendsOnlyOneRequest() = runTest {
        val vm = signedIn()
        spotify.answers[QUEUE_ADD_KEY] = { status(204).setHeadersDelay(LATE_MS, TimeUnit.MILLISECONDS) }
        spotify.asked.clear()
        vm.addToQueue(track)
        vm.addToQueue(track)
        letAnswersArrive(1_000)
        assertEquals(1, spotify.timesAsked(QUEUE_ADD_KEY))
    }

    @Test
    fun doublePressPlayTrack_sendsOnlyOneRequest() = runTest {
        val vm = signedIn()
        spotify.answers[FakeSpotify.PLAY] = { status(204).setHeadersDelay(LATE_MS, TimeUnit.MILLISECONDS) }
        spotify.asked.clear()
        vm.playTrack(track)
        vm.playTrack(track)
        letAnswersArrive(1_000)
        assertEquals(1, spotify.timesAsked(FakeSpotify.PLAY))
    }

    @Test
    fun clearingSearchAfterFailure_clearsSearchErrorNotice() = runTest {
        val vm = signedIn()
        spotify.answers[FakeSpotify.SEARCH] = { status(502) }
        vm.updateSearchQuery("jazz")
        vm.submitSearch()
        vm.await { it.message != null && it.canRetry }
        vm.updateSearchQuery("")
        assertNull(vm.uiState.value.message)
        assertFalse(vm.uiState.value.canRetry)
    }

    @Test
    fun aPress_isShownAtOnce_andTakenBackWhenItFails() = runTest {
        spotify.answers[FakeSpotify.PLAYING] = { playingJson("t1", playing = false) }
        val vm = signedIn()
        spotify.answers[FakeSpotify.PLAY] = { status(502).setHeadersDelay(LATE_MS, TimeUnit.MILLISECONDS) }
        spotify.asked.clear()
        vm.togglePlayPause()
        assertEquals("the button says Pause now", true, vm.uiState.value.nowPlaying?.isPlaying)
        vm.await { it.message != null }
        assertEquals("and Play again", false, vm.uiState.value.nowPlaying?.isPlaying)
        vm.togglePlayPause()
        letAnswersArrive(1_000)
        val sent = spotify.asked.filter { it == FakeSpotify.PLAY || it == FakeSpotify.PAUSE }
        assertEquals(listOf(FakeSpotify.PLAY, FakeSpotify.PLAY), sent)
    }

    @Test
    fun signOutDuringSlowRequest_dropsLateAnswerAndShowsSignedOut() = runTest {
        val vm = signedIn()
        spotify.answers[FakeSpotify.SEARCH] = {
            MockResponse()
                .setBody("""{"tracks":{"items":[${trackJson("t1")}]}}""")
                .setHeadersDelay(LATE_MS, TimeUnit.MILLISECONDS)
        }
        vm.updateSearchQuery("late")
        vm.submitSearch()
        letAnswersArrive(50)
        vm.signOut()
        vm.await { it.auth == SpotifyAuthState.SignedOut }
        letAnswersArrive(600)
        val state = vm.uiState.value
        assertEquals(SpotifyAuthState.SignedOut, state.auth)
        assertTrue(state.searchResults.isEmpty)
        assertNull(state.message)
    }
}
