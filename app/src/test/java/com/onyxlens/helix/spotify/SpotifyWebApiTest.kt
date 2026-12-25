package com.onyxlens.helix.spotify

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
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
class SpotifyWebApiTest {
    private lateinit var server: MockWebServer

    @Before fun setUp() { server = MockWebServer().also { it.start() } }

    @After fun tearDown() { server.shutdown() }

    private suspend fun signedIn(env: TestEnv) {
        server.enqueue(MockResponse().setBody(tokenJson("access-1")))
        env.signInVia()
        server.takeRequest()
    }

    @Test
    fun currentlyPlayingParsesMusicTrackHandles204AndFiltersNonMusic() = runTest {
        val env = TestEnv(server, this)
        signedIn(env)

        server.enqueue(
            MockResponse().setBody(
                """{"is_playing":true,"progress_ms":42000,"currently_playing_type":"track","item":{"id":"t1","type":"track","name":"Midnight City","uri":"spotify:track:t1","duration_ms":243000,"album":{"name":"Hurry Up"},"artists":[{"name":"M83"}]}}""",
            ),
        )
        val playing = env.api.currentlyPlaying().getOrThrow()!!
        assertTrue(playing.isPlaying)
        assertEquals(42_000L, playing.progressMs)
        assertEquals(243_000L, playing.durationMs)
        assertEquals(
            SpotifyTrack("t1", "Midnight City", "M83", "spotify:track:t1", album = "Hurry Up", durationMs = 243_000L),
            playing.track,
        )
        assertEquals("/v1/me/player/currently-playing", server.takeRequest().path)

        server.enqueue(MockResponse().setResponseCode(204))
        assertNull(env.api.currentlyPlaying().getOrThrow())
        server.takeRequest()

        server.enqueue(
            MockResponse().setBody(
                """{"is_playing":true,"progress_ms":1000,"currently_playing_type":"episode","item":{"id":"ep1","type":"episode","name":"Podcast"}}""",
            ),
        )
        assertNull(env.api.currentlyPlaying().getOrThrow()!!.track)
    }

    @Test
    fun libraryParsesPlaylistsPlaylistItemsSavedAlbumsAlbumTracksAndLikedSongs() = runTest {
        val env = TestEnv(server, this)
        signedIn(env)

        server.enqueue(
            MockResponse().setBody(
                """{"items":[{"id":"p1","name":"Synthwave","uri":"spotify:playlist:p1","owner":{"display_name":"Alex"},"items":{"total":12}}]}""",
            ),
        )
        server.enqueue(
            MockResponse().setBody(
                """{"items":[{"item":{"id":"t1","type":"track","name":"Nightcall","uri":"spotify:track:t1","duration_ms":258000,"album":{"name":"OutRun"},"artists":[{"name":"Kavinsky"}]}},{"track":{"id":"t2","type":"track","name":"Pacific","uri":"spotify:track:t2","artists":[{"name":"808 State"}]}},{"item":{"id":"ep1","type":"episode","name":"Ignored"}},{"item":{"id":"loc","is_local":true,"name":"Local"}}]}""",
            ),
        )
        server.enqueue(
            MockResponse().setBody(
                """{"items":[{"album":{"id":"a1","name":"Discovery","uri":"spotify:album:a1","total_tracks":14,"artists":[{"name":"Daft Punk"}]}}]}""",
            ),
        )
        server.enqueue(
            MockResponse().setBody(
                """{"items":[{"id":"at1","name":"One More Time","uri":"spotify:track:at1","duration_ms":320000,"artists":[{"name":"Daft Punk"}]}]}""",
            ),
        )
        server.enqueue(
            MockResponse().setBody(
                """{"items":[{"track":{"id":"lt1","name":"Starlight","uri":"spotify:track:lt1","artists":[{"name":"Muse"},{"name":"Guest"}]}}]}""",
            ),
        )

        assertEquals(
            listOf(SpotifyPlaylist("p1", "Synthwave", "spotify:playlist:p1", 12, owner = "Alex")),
            env.api.playlists().getOrThrow(),
        )
        val playlistTracks = env.api.playlistTracks("p1").getOrThrow()
        assertEquals(listOf("Nightcall", "Pacific"), playlistTracks.map { it.name })

        assertEquals(
            listOf(SpotifyAlbum("a1", "Discovery", "Daft Punk", "spotify:album:a1", trackCount = 14)),
            env.api.savedAlbums().getOrThrow(),
        )
        val albumTracks = env.api.albumTracks("a1", albumName = "Discovery").getOrThrow()
        assertEquals("Discovery", albumTracks.single().album)
        assertEquals("Muse, Guest", env.api.likedSongs().getOrThrow().single().artists)

        assertEquals("Bearer access-1", server.takeRequest().getHeader("Authorization"))
        assertEquals("/v1/playlists/p1/items?limit=50", server.takeRequest().path)
        assertEquals("/v1/me/albums?limit=50", server.takeRequest().path)
        assertEquals("/v1/albums/a1/tracks?limit=50", server.takeRequest().path)
        assertEquals("/v1/me/tracks?limit=50", server.takeRequest().path)
    }

    @Test
    fun searchCapsLimitAtTenFiltersMusicAndSkipsBlankQuery() = runTest {
        val env = TestEnv(server, this)
        signedIn(env)

        assertTrue(env.api.search("   ").getOrThrow().isEmpty)
        assertEquals(0, server.requestCount - 1)

        server.enqueue(
            MockResponse().setBody(
                """{
                    "tracks":{"items":[{"id":"st1","type":"track","name":"Digital Love","uri":"spotify:track:st1","artists":[{"name":"Daft Punk"}]}]},
                    "albums":{"items":[{"id":"sa1","name":"Discovery","uri":"spotify:album:sa1","total_tracks":14,"artists":[{"name":"Daft Punk"}]}]},
                    "playlists":{"items":[{"id":"sp1","name":"French Touch","uri":"spotify:playlist:sp1","tracks":{"total":20}}]}
                }""",
            ),
        )
        val res = env.api.search("daft punk", limit = 50).getOrThrow()
        assertEquals(listOf("Digital Love"), res.tracks.map { it.name })
        assertEquals(listOf("Discovery"), res.albums.map { it.name })
        assertEquals(listOf("French Touch"), res.playlists.map { it.name })

        val req = server.takeRequest()
        val reqUrl = req.requestUrl!!
        assertEquals("/v1/search", reqUrl.encodedPath)
        assertEquals("daft punk", reqUrl.queryParameter("q"))
        assertEquals("track,album,playlist", reqUrl.queryParameter("type"))
        assertEquals("10", reqUrl.queryParameter("limit"))
    }

    @Test
    fun queueParsesUpcomingMusicTracksAndAddToQueuePostsUri() = runTest {
        val env = TestEnv(server, this)
        signedIn(env)

        server.enqueue(
            MockResponse().setBody(
                """{
                    "currently_playing":{"id":"c1","type":"track","name":"Intro","uri":"spotify:track:c1","artists":[{"name":"XX"}]},
                    "queue":[
                        {"id":"q1","type":"track","name":"Islands","uri":"spotify:track:q1","artists":[{"name":"XX"}]},
                        {"id":"ep9","type":"episode","name":"Podcast Episode","uri":"spotify:episode:ep9"}
                    ]
                }""",
            ),
        )
        val q = env.api.queue().getOrThrow()
        assertEquals("Intro", q.currentlyPlaying?.name)
        assertEquals(listOf("Islands"), q.queue.map { it.name })
        assertEquals("/v1/me/player/queue", server.takeRequest().path)

        server.enqueue(MockResponse().setResponseCode(204))
        assertTrue(env.api.addToQueue("spotify:track:q1").isSuccess)
        val addReq = server.takeRequest()
        assertEquals("POST", addReq.method)
        assertEquals("/v1/me/player/queue", addReq.requestUrl?.encodedPath)
        assertEquals("spotify:track:q1", addReq.requestUrl?.queryParameter("uri"))
    }

    @Test
    fun likesUseUnifiedLibraryEndpointsAndBatchContainsAt40() = runTest {
        val env = TestEnv(server, this)
        signedIn(env)

        val uris = (1..45).map { "spotify:track:t$it" }
        server.enqueue(MockResponse().setBody((1..40).joinToString(",", "[", "]") { (it % 2 == 0).toString() }))
        server.enqueue(MockResponse().setBody("[true,false,true,false,true]"))

        val savedMap = env.api.areTracksSaved(uris).getOrThrow()
        assertEquals(45, savedMap.size)
        assertFalse(savedMap["spotify:track:t1"]!!)
        assertTrue(savedMap["spotify:track:t2"]!!)
        assertTrue(savedMap["spotify:track:t45"]!!)
        val containsReq1 = server.takeRequest()
        val containsReq2 = server.takeRequest()
        assertEquals("/v1/me/library/contains", containsReq1.requestUrl?.encodedPath)
        assertEquals(40, containsReq1.requestUrl?.queryParameter("uris")?.split(',')?.size)
        assertEquals(5, containsReq2.requestUrl?.queryParameter("uris")?.split(',')?.size)

        server.enqueue(MockResponse().setResponseCode(200))
        assertTrue(env.api.setTrackSaved("spotify:track:t1", saved = true).isSuccess)
        val putReq = server.takeRequest()
        assertEquals("PUT", putReq.method)
        assertEquals("/v1/me/library", putReq.requestUrl?.encodedPath)
        assertEquals("spotify:track:t1", putReq.requestUrl?.queryParameter("uris"))

        server.enqueue(MockResponse().setResponseCode(200))
        assertTrue(env.api.setTrackSaved("spotify:track:t1", saved = false).isSuccess)
        val delReq = server.takeRequest()
        assertEquals("DELETE", delReq.method)
        assertEquals("/v1/me/library", delReq.requestUrl?.encodedPath)
        assertEquals("spotify:track:t1", delReq.requestUrl?.queryParameter("uris"))
    }

    @Test
    fun playbackAndTransportEndpointsSendExpectedMethodPathAndPayload() = runTest {
        val env = TestEnv(server, this)
        signedIn(env)

        repeat(7) { server.enqueue(MockResponse().setResponseCode(204)) }
        assertTrue(env.api.startContext("spotify:playlist:p1", offsetTrackUri = "spotify:track:t2").isSuccess)
        assertTrue(env.api.startTrack("spotify:track:t1").isSuccess)
        assertTrue(env.api.pausePlayback().isSuccess)
        assertTrue(env.api.resumePlayback().isSuccess)
        assertTrue(env.api.skipToNext().isSuccess)
        assertTrue(env.api.skipToPrevious().isSuccess)
        assertTrue(env.api.seekPlayback(95_000L).isSuccess)

        val playCtx = server.takeRequest()
        assertEquals("PUT", playCtx.method)
        assertEquals("/v1/me/player/play", playCtx.path)
        assertEquals("""{"context_uri":"spotify:playlist:p1","offset":{"uri":"spotify:track:t2"}}""", playCtx.body.readUtf8())

        val playTrack = server.takeRequest()
        assertEquals("""{"uris":["spotify:track:t1"]}""", playTrack.body.readUtf8())

        assertEquals("PUT" to "/v1/me/player/pause", server.takeRequest().let { it.method to it.path })
        assertEquals("PUT" to "/v1/me/player/play", server.takeRequest().let { it.method to it.path })
        assertEquals("POST" to "/v1/me/player/next", server.takeRequest().let { it.method to it.path })
        assertEquals("POST" to "/v1/me/player/previous", server.takeRequest().let { it.method to it.path })
        assertEquals("PUT" to "/v1/me/player/seek?position_ms=95000", server.takeRequest().let { it.method to it.path })
    }

    @Test
    fun mapsErrorsRateLimitMalformedAndRefreshesOnceOn401() = runTest {
        val env = TestEnv(server, this)
        signedIn(env)

        server.enqueue(MockResponse().setResponseCode(403))
        assertTrue(env.api.startTrack("spotify:track:x").exceptionOrNull() is SpotifyApiException.Forbidden)

        server.enqueue(MockResponse().setResponseCode(404))
        assertTrue(env.api.startTrack("spotify:track:x").exceptionOrNull() is SpotifyApiException.NotFound)

        server.enqueue(MockResponse().setResponseCode(429).addHeader("Retry-After", "7"))
        val rateLimited = env.api.playlists().exceptionOrNull() as SpotifyApiException.RateLimited
        assertEquals(7L, rateLimited.retryAfterSeconds)
        env.steadyMs.addAndGet(7_000)

        server.enqueue(MockResponse().setResponseCode(502))
        assertEquals(502, (env.api.playlists().exceptionOrNull() as SpotifyApiException.Http).code)

        server.enqueue(MockResponse().setBody("{not-valid-json"))
        assertTrue(env.api.playlists().exceptionOrNull() is SpotifyApiException.Malformed)

        repeat(5) { server.takeRequest() }

        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setBody(tokenJson("access-2", refresh = null)))
        server.enqueue(MockResponse().setBody("""{"items":[]}"""))
        assertTrue(env.api.playlists().isSuccess)
        assertEquals("Bearer access-1", server.takeRequest().getHeader("Authorization"))
        server.takeRequest() // refresh exchange
        assertEquals("Bearer access-2", server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun persistent401FailsUnauthorizedWithoutLooping() = runTest {
        val env = TestEnv(server, this)
        signedIn(env)
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setBody(tokenJson("access-2")))
        server.enqueue(MockResponse().setResponseCode(401))
        assertTrue(env.api.playlists().exceptionOrNull() is SpotifyApiException.Unauthorized)
        assertEquals(4, server.requestCount)
    }

    @Test
    fun notSignedInFailsWithoutNetwork() = runTest {
        val env = TestEnv(server, this)
        assertTrue(env.api.playlists().exceptionOrNull() is SpotifyApiException.NotSignedIn)
        assertEquals(0, server.requestCount)
    }
}
