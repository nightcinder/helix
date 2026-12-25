package com.onyxlens.helix.testmode

import com.onyxlens.helix.spotify.LocalPlayerState
import com.onyxlens.helix.spotify.LocalSpotifyPlayer
import com.onyxlens.helix.spotify.SpotifyApiException
import com.onyxlens.helix.spotify.SpotifyAuthService
import com.onyxlens.helix.spotify.SpotifyAuthState
import com.onyxlens.helix.spotify.SpotifyClientConfig
import com.onyxlens.helix.spotify.SpotifyTrack
import com.onyxlens.helix.spotify.SpotifyWebApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The sample account does what `docs/testing.md` says, seen through the real clients. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SampleSpotifyTest {
    private var now = 0L
    private val waits = mutableListOf<Long>()
    private val app = SampleSpotifyApp { now }
    private val client = SampleSpotifyServer.client(SampleSpotifyServer(app, pause = { waits += it }))
    private val store = SampleSpotifyServer.signedInStore()
    private val auth = SpotifyAuthService(
        client = client,
        store = store,
        config = SpotifyClientConfig(buildClientId = "testmode", store = store),
        scope = CoroutineScope(Dispatchers.Unconfined),
        accountsBaseUrl = "https://accounts.example.com",
    )
    private val api = SpotifyWebApi(client, auth)
    private val player = LocalSpotifyPlayer(app)

    private suspend fun songs(list: String): List<SpotifyTrack> {
        val playlist = api.playlists().getOrThrow().single { it.name == list }
        return api.playlistTracks(playlist.id).getOrThrow()
    }

    private suspend fun tryState(name: String) =
        api.startTrack(songs("Try a state").single { it.name == name }.uri).getOrThrow()

    @Test
    fun theAppOnTheDevice_isSilentButKeepsTime() {
        app.play()
        now += 5_000
        assertEquals("First light" to 47_000L, app.snapshot().let { it.title to it.positionMs })
        app.next()
        now += 1_000
        assertEquals("Kettle song" to 1_000L, app.snapshot().let { it.title to it.positionMs })
        app.pause()
        app.seekTo(9_000)
        now += 1_000
        assertEquals(9_000L, app.snapshot().positionMs)
        repeat(2) { app.next() }
        app.play()
        assertEquals("Stuck record" to false, app.snapshot().let { it.title to it.isPlaying })
        repeat(9) { app.next() }
        assertEquals("First light", app.snapshot().title)
        player.refresh()
        assertTrue(player.state.value is LocalPlayerState.Active)
    }

    @Test
    fun bothWaysToThePlayer_showTheSame() = runBlocking {
        val songs = songs("Morning coffee")
        api.startContext("spotify:playlist:morning", songs[1].uri).getOrThrow()
        now += 5_000
        player.refresh()
        val here = (player.state.value as LocalPlayerState.Active).snapshot
        val there = api.currentlyPlaying().getOrThrow()
        assertEquals("Kettle song", here.title)
        assertEquals(here.mediaId, there?.track?.uri)
        assertEquals(5_000L, here.positionMs)
        assertEquals(5_000L, there?.progressMs)
        assertTrue(here.isPlaying)

        api.pausePlayback().getOrThrow()
        now += 5_000
        assertEquals(5_000L, app.snapshot().positionMs)
        assertFalse(app.snapshot().isPlaying)
    }

    @Test
    fun theLibrary_hasTheSameSongTwice_andLikesThatStay() = runBlocking {
        val songs = songs("Morning coffee")
        assertEquals(songs.first(), songs.last())
        assertTrue(api.savedAlbums().getOrThrow().isNotEmpty())
        assertEquals(emptyList<SpotifyTrack>(), songs("Empty playlist"))
        val uri = songs[1].uri
        assertEquals(mapOf(uri to false), api.areTracksSaved(listOf(uri)).getOrThrow())
        api.setTrackSaved(uri, saved = true).getOrThrow()
        assertEquals(uri, api.likedSongs().getOrThrow().first().uri)
        api.setTrackSaved(uri, saved = false).getOrThrow()
        assertEquals(mapOf(uri to false), api.areTracksSaved(listOf(uri)).getOrThrow())
    }

    @Test
    fun aQueuedSong_isNext() = runBlocking {
        val songs = songs("Morning coffee")
        api.addToQueue(songs[2].uri).getOrThrow()
        assertEquals(songs[2].uri, api.queue().getOrThrow().queue.first().uri)
        api.skipToNext().getOrThrow()
        assertEquals(songs[2].uri, app.snapshot().mediaId)
    }

    @Test
    fun theStuckRecord_takesPlay_andStaysSilent() = runBlocking {
        val stuck = songs("Morning coffee").single { it.name == "Stuck record" }
        api.startTrack(stuck.uri).getOrThrow()
        api.pausePlayback().getOrThrow()
        api.resumePlayback().getOrThrow()
        assertFalse(app.snapshot().isPlaying)
    }

    @Test
    fun theBrokenList_failsOnce_andTheSlowOneWaits() = runBlocking {
        val broken = runCatching { songs("Broken playlist") }.exceptionOrNull()
        assertTrue("$broken", broken is SpotifyApiException.Http)
        assertEquals(2, songs("Broken playlist").size)
        songs("Slow playlist")
        assertEquals(listOf(4_000L), waits)
    }

    @Test
    fun eachState_canBeTried_andPutBack() = runBlocking {
        tryState("Take notification access away")
        player.refresh()
        assertEquals(LocalPlayerState.NeedsNotificationAccess, player.state.value)
        assertNull(api.currentlyPlaying().getOrThrow())

        tryState("Remove the Spotify app")
        player.refresh()
        assertEquals(LocalPlayerState.LocalPlayerUnavailable(installed = false), player.state.value)
        val refusal = api.startContext("spotify:playlist:morning").exceptionOrNull()
        assertTrue("$refusal", refusal is SpotifyApiException.NotFound)

        tryState("Close the Spotify app")
        player.refresh()
        assertEquals(LocalPlayerState.LocalPlayerUnavailable(installed = true), player.state.value)

        tryState("Put everything back")
        player.refresh()
        assertTrue(player.state.value is LocalPlayerState.Active)
    }

    @Test
    fun withoutNotificationAccess_theAccountStillPlays() = runBlocking {
        tryState("Take notification access away")
        api.startContext("spotify:playlist:morning").getOrThrow()
        assertEquals(true, api.currentlyPlaying().getOrThrow()?.isPlaying)
        player.refresh()
        assertEquals(LocalPlayerState.NeedsNotificationAccess, player.state.value)
    }

    @Test
    fun theSearchWords_andTheRefusal() = runBlocking {
        auth.refreshState()
        assertTrue(api.search("road").getOrThrow().tracks.isNotEmpty())
        assertTrue(api.search("no such song").getOrThrow().isEmpty)
        // A client that was told to wait sends nothing for a while, so this one is not used again.
        val tooFast = SpotifyWebApi(client, auth).search("too fast").exceptionOrNull()
        assertEquals(20L, (tooFast as? SpotifyApiException.RateLimited)?.retryAfterSeconds)
        val refused = runCatching { tryState("Be refused") }.exceptionOrNull()
        assertTrue("$refused", refused is SpotifyApiException.Forbidden)
        assertTrue(api.search("sign out").isFailure)
        assertEquals(SpotifyAuthState.SignedOut, auth.state.value)
    }
}
