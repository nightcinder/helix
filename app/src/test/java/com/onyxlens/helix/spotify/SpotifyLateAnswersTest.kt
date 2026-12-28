package com.onyxlens.helix.spotify

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

private const val LIKED = "GET /v1/me/tracks"
private const val CONTAINS = "GET /v1/me/library/contains"
private const val LATE_MS = 400L

/** Two questions about the same thing, of which the older one is answered last. */
@OptIn(ExperimentalCoroutinesApi::class)
class SpotifyLateAnswersTest {
    private val spotify = FakeSpotify()
    private lateinit var server: MockWebServer
    private val models = mutableListOf<SpotifyViewModel>()
    private val song = SpotifyTrack("t1", "Song", "Artist", "spotify:track:t1")
    private lateinit var main: TestDispatcher

    @Before
    fun setUp() {
        server = MockWebServer().also {
            it.dispatcher = spotify
            it.start()
        }
        main = UnconfinedTestDispatcher()
        Dispatchers.setMain(main)
    }

    @After
    fun tearDown() {
        server.shutdown()
        stopAll(models)
        Dispatchers.resetMain()
    }

    private suspend fun TestScope.signedIn(): SpotifyViewModel {
        val env = TestEnv(server, this)
        env.signInVia()
        val player = LocalSpotifyPlayer(LocalSpotifyPlayerTest.FakeSource(access = false))
        val vm = SpotifyViewModel(env.auth, env.api, player, env.config)
        models += vm
        vm.await { it.isSignedIn && !it.isLoading }
        return vm
    }

    private fun late(answer: MockResponse) = answer.setHeadersDelay(LATE_MS, TimeUnit.MILLISECONDS)

    private fun liked(vararg ids: String) =
        MockResponse().setBody("""{"items":[${ids.joinToString(",") { """{"track":${trackJson(it)}}""" }}]}""")

    private fun queueOf(id: String) =
        MockResponse().setBody("""{"currently_playing":null,"queue":[${trackJson(id)}]}""")

    @Test
    fun comingBackToThePanel_readsTheSongAtOnce() = runTest {
        spotify.answers[FakeSpotify.PLAYING] = { playingJson("t1", playing = true) }
        val vm = signedIn()
        vm.start()
        vm.await { it.nowPlaying?.track?.name == "Song t1" }
        vm.stop()
        letAnswersArrive(100)
        spotify.asked.clear()
        spotify.answers[FakeSpotify.PLAYING] = { playingJson("t2", playing = false) }

        vm.start()
        try {
            // Drive only work due now: the 1 s tick delay must not advance for the read to count as immediate.
            val deadline = System.currentTimeMillis() + 1_000
            while (vm.uiState.value.nowPlaying?.track?.name != "Song t2" && System.currentTimeMillis() < deadline) {
                main.scheduler.runCurrent()
                Thread.sleep(10)
            }
            assertEquals("Song t2", vm.uiState.value.nowPlaying?.track?.name)
            assertEquals(false, vm.uiState.value.nowPlaying?.isPlaying)
        } finally {
            vm.stop()
        }
    }

    @Test
    fun pressesOnPlay_goBackAndForth_beforeSpotifySaysSo() = runTest {
        // Spotify still says that it plays, whatever was asked.
        spotify.answers[FakeSpotify.PLAYING] = { playingJson("t1", playing = true) }
        val vm = signedIn()
        spotify.asked.clear()
        repeat(4) { vm.togglePlayPause() }
        letAnswersArrive(800)
        val sent = spotify.asked.filter { it == FakeSpotify.PLAY || it == FakeSpotify.PAUSE }
        assertEquals(listOf(FakeSpotify.PAUSE, FakeSpotify.PLAY, FakeSpotify.PAUSE, FakeSpotify.PLAY), sent)
    }

    @Test
    fun aLateQueue_doesNotReplaceTheNewOne() = runTest {
        val vm = signedIn()
        spotify.asked.clear()
        spotify.answers[FakeSpotify.QUEUE] = { late(queueOf("old")) }
        vm.loadBrowse()
        while (FakeSpotify.QUEUE !in spotify.asked) letAnswersArrive(5)
        letAnswersArrive(50)
        spotify.answers[FakeSpotify.QUEUE] = { queueOf("new") }
        vm.refreshQueue()
        letAnswersArrive(800)
        vm.await { !it.isLoading }
        assertEquals(listOf("new"), vm.uiState.value.queue.map { it.id })
    }

    @Test
    fun aLateAnswerOfThePlayer_doesNotUndoASeek() = runTest {
        spotify.answers[FakeSpotify.PLAYING] = { playingJson("t1", playing = true, progressMs = 10_000) }
        val vm = signedIn()
        spotify.answers[FakeSpotify.PLAYING] = { late(playingJson("t1", playing = true, progressMs = 11_000)) }
        vm.loadBrowse()
        letAnswersArrive(100)
        vm.seekTo(90_000)
        letAnswersArrive(800)
        assertEquals(90_000L, vm.uiState.value.nowPlaying?.progressMs)
    }

    @Test
    fun aLikeThatIsNotAmongTheNewestOnes_isAskedForByName() = runTest {
        // Two songs were liked. One is not in the new list: it is only older now, or it was taken away elsewhere.
        for (stillLiked in listOf(true, false)) {
            spotify.answers[LIKED] = { liked("t1", "t2") }
            spotify.answers[CONTAINS] = { MockResponse().setBody("[$stillLiked]") }
            val vm = signedIn()
            assertEquals(setOf("spotify:track:t1", "spotify:track:t2"), vm.uiState.value.likedTrackUris)
            spotify.answers[LIKED] = { liked("t3", "t1") }
            vm.loadBrowse()
            vm.await { state -> !state.isLoading && state.likedSongs.any { it.id == "t3" } }
            assertEquals(stillLiked, "spotify:track:t2" in vm.uiState.value.likedTrackUris)
        }
    }

    @Test
    fun aLateHeart_doesNotUndoALike() = runTest {
        val vm = signedIn()
        spotify.answers[CONTAINS] = { late(MockResponse().setBody("[false]")) }
        spotify.answers["GET /v1/albums/a1/tracks"] = { MockResponse().setBody("""{"items":[${trackJson("t1")}]}""") }
        vm.openAlbum(SpotifyAlbum("a1", "Album", "Artist", "spotify:album:a1"))
        while (CONTAINS !in spotify.asked) letAnswersArrive(5)
        vm.toggleLike(song)
        vm.await { song.uri in it.likedTrackUris }
        vm.await { it.openCollection?.isLoading == false }
        assertTrue(song.uri in vm.uiState.value.likedTrackUris)
    }
}
