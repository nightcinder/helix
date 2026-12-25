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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SpotifyViewModelTest {
    private lateinit var server: MockWebServer
    private val models = mutableListOf<SpotifyViewModel>()

    @Before fun setUp() {
        server = MockWebServer().also { it.start() }
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After fun tearDown() {
        server.shutdown()
        // A view model left running reaches for Dispatchers.Main during a later test, and fails that one.
        stopAll(models)
        Dispatchers.resetMain()
    }

    private fun model(env: TestEnv) =
        SpotifyViewModel(env.auth, env.api, LocalSpotifyPlayer(LocalSpotifyPlayerTest.FakeSource()), env.config)
            .also(models::add)

    /** The Web API runs on real IO threads, so wait on real time rather than the test scheduler. */
    private suspend fun await(vm: SpotifyViewModel, predicate: (SpotifyUiState) -> Boolean) {
        withContext(Dispatchers.Default) { withTimeout(5_000) { vm.uiState.first(predicate) } }
    }

    @Test
    fun unconfiguredShowsNotConfiguredWhileLocalControlsStillWork() = runTest {
        val env = TestEnv(server, this, clientId = "")
        val session = LocalSpotifyPlayerTest.FakeSession()
        val local = LocalSpotifyPlayer(LocalSpotifyPlayerTest.FakeSource(session = session))
        val vm = SpotifyViewModel(env.auth, env.api, local, env.config).also(models::add)

        assertEquals(SpotifyAuthState.NotConfigured, vm.uiState.value.auth)
        assertFalse(vm.uiState.value.isConfigured)
        vm.togglePlayPause()
        assertEquals(listOf("play"), session.calls)
        assertTrue(vm.uiState.value.local is LocalPlayerState.Active)
        var opened = false
        vm.signIn { opened = true }
        assertFalse(opened)
        assertEquals(SpotifyAuthService.NOT_CONFIGURED, vm.uiState.value.message)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun twoPlacesThatShowSpotify_keepItGoingUntilTheLastOneCloses() = runTest {
        val env = TestEnv(server, this, clientId = "")
        val source = LocalSpotifyPlayerTest.FakeSource(session = LocalSpotifyPlayerTest.FakeSession())
        val vm = SpotifyViewModel(env.auth, env.api, LocalSpotifyPlayer(source), env.config).also(models::add)
        vm.start()
        vm.start()
        vm.stop()
        assertTrue(source.listenerRegistered)
        vm.stop()
        assertFalse(source.listenerRegistered)
        vm.stop()
        vm.start()
        assertTrue(source.listenerRegistered)
        vm.stop()
    }

    @Test
    fun missingNotificationAccessLoadsBrowseAndSupportsWebTransportFallback() = runTest {
        val env = TestEnv(server, this)
        server.enqueue(MockResponse().setBody(tokenJson("a")))
        env.signInVia()
        server.enqueueInitialBrowse(
            nowPlayingBody = """{"is_playing":true,"progress_ms":10000,"currently_playing_type":"track","item":{"id":"t1","type":"track","name":"Genesis","uri":"spotify:track:t1","duration_ms":200000,"artists":[{"name":"Justice"}]}}""",
            playlistsBody = """{"items":[{"id":"p1","name":"Club","uri":"spotify:playlist:p1","items":{"total":4}}]}""",
            albumsBody = """{"items":[{"album":{"id":"a1","name":"Cross","uri":"spotify:album:a1","total_tracks":12,"artists":[{"name":"Justice"}]}}]}""",
            likedBody = """{"items":[{"track":{"id":"t1","name":"Genesis","uri":"spotify:track:t1","artists":[{"name":"Justice"}]}}]}""",
            queueBody = """{"currently_playing":null,"queue":[{"id":"t1","type":"track","name":"Genesis","uri":"spotify:track:t1","artists":[{"name":"Justice"}]}]}""",
        )

        val vm = SpotifyViewModel(
            env.auth,
            env.api,
            LocalSpotifyPlayer(LocalSpotifyPlayerTest.FakeSource(access = false)),
            env.config,
        ).also(models::add)
        await(vm) { !it.isLoading && it.playlists.isNotEmpty() && it.savedAlbums.isNotEmpty() }
        assertEquals(LocalPlayerState.NeedsNotificationAccess, vm.uiState.value.local)
        assertTrue(vm.uiState.value.isSignedIn)
        assertEquals("Genesis", vm.uiState.value.nowPlaying?.track?.name)
        assertTrue("spotify:track:t1" in vm.uiState.value.likedTrackUris)
        assertEquals(listOf("Club"), vm.uiState.value.playlists.map { it.name })
        assertEquals(listOf("Cross"), vm.uiState.value.savedAlbums.map { it.name })

        // Web fallback transport when local session is unavailable: pause + refresh currently-playing.
        server.enqueue(MockResponse().setResponseCode(204))
        server.enqueue(
            MockResponse().setBody(
                """{"is_playing":false,"progress_ms":12000,"currently_playing_type":"track","item":{"id":"t1","type":"track","name":"Genesis","uri":"spotify:track:t1","duration_ms":200000,"artists":[{"name":"Justice"}]}}""",
            ),
        )
        vm.togglePlayPause()
        await(vm) { it.nowPlaying?.isPlaying == false }
    }

    @Test
    fun libraryDrilldownSearchQueueAndLikesFlowThroughWebApi() = runTest {
        val env = TestEnv(server, this)
        server.enqueue(MockResponse().setBody(tokenJson("a")))
        env.signInVia()
        server.enqueueInitialBrowse(
            playlistsBody = """{"items":[{"id":"p1","name":"Mix","uri":"spotify:playlist:p1","items":{"total":1}}]}""",
        )

        val vm = model(env)
        await(vm) { !it.isLoading && it.playlists.size == 1 }

        // Open playlist -> fetches items + checks library/contains.
        server.enqueue(
            MockResponse().setBody(
                """{"items":[{"item":{"id":"t2","type":"track","name":"Veridis Quo","uri":"spotify:track:t2","artists":[{"name":"Daft Punk"}]}}]}""",
            ),
        )
        server.enqueue(MockResponse().setBody("[false]"))
        vm.openPlaylist(vm.uiState.value.playlists.single())
        await(vm) { it.openCollection?.tracks?.size == 1 }
        assertEquals("Veridis Quo", vm.uiState.value.openCollection?.tracks?.single()?.name)
        vm.closeCollection()
        assertNull(vm.uiState.value.openCollection)

        // Search -> fetches search results + checks library/contains for new tracks.
        server.enqueue(
            MockResponse().setBody(
                """{"tracks":{"items":[{"id":"t3","type":"track","name":"Voyager","uri":"spotify:track:t3","artists":[{"name":"Daft Punk"}]}]},"albums":{"items":[]},"playlists":{"items":[]}}""",
            ),
        )
        server.enqueue(MockResponse().setBody("[false]"))
        vm.updateSearchQuery("voyager")
        vm.submitSearch()
        await(vm) { it.hasSearched && !it.isSearching && it.searchResults.tracks.size == 1 }
        val voyager = vm.uiState.value.searchResults.tracks.single()

        // Add to queue -> POST /v1/me/player/queue + GET /v1/me/player/queue.
        server.enqueue(MockResponse().setResponseCode(204))
        server.enqueue(
            MockResponse().setBody(
                """{"currently_playing":null,"queue":[{"id":"t3","type":"track","name":"Voyager","uri":"spotify:track:t3","artists":[{"name":"Daft Punk"}]}]}""",
            ),
        )
        vm.addToQueue(voyager)
        await(vm) { it.queue.any { q -> q.uri == "spotify:track:t3" } }

        // Toggle like ON -> PUT /v1/me/library, then OFF -> DELETE /v1/me/library.
        server.enqueue(MockResponse().setResponseCode(200))
        vm.toggleLike(voyager)
        await(vm) { "spotify:track:t3" in it.likedTrackUris && it.likedSongs.any { s -> s.uri == "spotify:track:t3" } }

        server.enqueue(MockResponse().setResponseCode(200))
        vm.toggleLike(voyager)
        await(vm) { "spotify:track:t3" !in it.likedTrackUris && it.likedSongs.none { s -> s.uri == "spotify:track:t3" } }
    }

    @Test
    fun closingCollectionWhileTracksLoadKeepsItClosed() = runTest {
        val env = TestEnv(server, this)
        server.enqueue(MockResponse().setBody(tokenJson("a")))
        env.signInVia()
        server.enqueueInitialBrowse(
            playlistsBody = """{"items":[{"id":"p1","name":"Mix","uri":"spotify:playlist:p1","items":{"total":1}}]}""",
        )
        val vm = model(env)
        await(vm) { !it.isLoading && it.playlists.size == 1 }

        server.enqueue(
            MockResponse()
                .setBodyDelay(400, java.util.concurrent.TimeUnit.MILLISECONDS)
                .setBody("""{"items":[{"item":{"id":"t2","type":"track","name":"Veridis Quo","uri":"spotify:track:t2","artists":[{"name":"Daft Punk"}]}}]}"""),
        )
        server.enqueue(MockResponse().setBody("[false]"))
        vm.openPlaylist(vm.uiState.value.playlists.single())
        assertTrue(vm.uiState.value.openCollection?.isLoading == true)
        vm.closeCollection()
        withContext(Dispatchers.Default) { kotlinx.coroutines.delay(1_000) }
        assertNull(vm.uiState.value.openCollection)
    }

    @Test
    fun newerCollectionIsNotReplacedByEarlierSlowResponse() = runTest {
        val env = TestEnv(server, this)
        server.enqueue(MockResponse().setBody(tokenJson("a")))
        env.signInVia()
        server.enqueueInitialBrowse(
            playlistsBody = """{"items":[{"id":"p1","name":"One","uri":"spotify:playlist:p1","items":{"total":1}},{"id":"p2","name":"Two","uri":"spotify:playlist:p2","items":{"total":1}}]}""",
        )
        val vm = model(env)
        await(vm) { !it.isLoading && it.playlists.size == 2 }
        val (one, two) = vm.uiState.value.playlists

        server.enqueue(
            MockResponse()
                .setBodyDelay(400, java.util.concurrent.TimeUnit.MILLISECONDS)
                .setBody("""{"items":[{"item":{"id":"t1","type":"track","name":"Slow","uri":"spotify:track:t1","artists":[{"name":"A"}]}}]}"""),
        )
        vm.openPlaylist(one)
        server.enqueue(
            MockResponse().setBody("""{"items":[{"item":{"id":"t2","type":"track","name":"Fast","uri":"spotify:track:t2","artists":[{"name":"B"}]}}]}"""),
        )
        server.enqueue(MockResponse().setBody("[false]"))
        vm.openPlaylist(two)
        await(vm) { it.openCollection?.tracks?.size == 1 }
        withContext(Dispatchers.Default) { kotlinx.coroutines.delay(1_000) }
        assertEquals("spotify:playlist:p2", vm.uiState.value.openCollection?.contextUri)
    }

    @Test
    fun playbackAndRateLimitErrorsSurfaceReadableMessagesAndCanBeDismissed() = runTest {
        val env = TestEnv(server, this)
        server.enqueue(MockResponse().setBody(tokenJson("a")))
        env.signInVia()
        server.enqueueInitialBrowse()
        val vm = model(env)
        await(vm) { !it.isLoading && server.requestCount == 6 }

        val track = SpotifyTrack("t1", "Song", "Artist", "spotify:track:t1")

        server.enqueue(MockResponse().setResponseCode(404))
        vm.playTrack(track)
        await(vm) { it.message == SpotifyViewModel.NO_ACTIVE_LOCAL_PLAYER }

        server.enqueue(MockResponse().setResponseCode(403))
        vm.addToQueue(track)
        await(vm) { it.message?.contains("Premium") == true }

        server.enqueue(MockResponse().setResponseCode(429).addHeader("Retry-After", "5"))
        vm.toggleLike(track)
        await(vm) { it.message?.contains("0:05") == true }

        vm.dismissMessage()
        assertNull(vm.uiState.value.message)
    }

    @Test
    fun resolveNowPlayingAndDurationFormattingHandleLocalAndWebStates() {
        val webTrack = SpotifyTrack("t9", "Solar Sailer", "Daft Punk", "spotify:track:t9", album = "TRON", durationMs = 162_000L)
        val web = SpotifyNowPlaying(track = webTrack, isPlaying = true, progressMs = 30_000L, durationMs = 162_000L)

        // Local active session takes precedence for position/playing, while inheriting track URI from matching web item.
        val localSnap = LocalPlaybackSnapshot("Solar Sailer", "Daft Punk", "TRON", null, false, 45_000L, 162_000L)
        val merged = resolveNowPlaying(LocalPlayerState.Active(localSnap), web, setOf("spotify:track:t9"))!!
        assertFalse(merged.isPlaying)
        assertEquals(45_000L, merged.positionMs)
        assertEquals("spotify:track:t9", merged.trackUri)
        assertTrue(merged.isLiked)

        // When local session is unavailable, web nowPlaying provides display metadata.
        val webOnly = resolveNowPlaying(LocalPlayerState.NeedsNotificationAccess, web, emptySet())!!
        assertTrue(webOnly.isPlaying)
        assertEquals(30_000L, webOnly.positionMs)
        assertFalse(webOnly.isLiked)

        assertNull(resolveNowPlaying(LocalPlayerState.NeedsNotificationAccess, null, emptySet()))
        assertEquals("0:00", formatSpotifyDuration(-500L))
        assertEquals("2:42", formatSpotifyDuration(162_000L))
        assertEquals("1:01:05", formatSpotifyDuration(3_665_000L))
    }
}
