package com.onyxlens.helix.spotify

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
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

/** Spotify refuses, does not answer, or answers late. */
@OptIn(ExperimentalCoroutinesApi::class)
class SpotifyTroubleTest {
    private val spotify = FakeSpotify()
    private lateinit var server: MockWebServer
    private lateinit var env: TestEnv
    private val models = mutableListOf<SpotifyViewModel>()
    private val song = SpotifyTrack("t1", "Song", "Artist", "spotify:track:t1")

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

    private fun slow(answer: MockResponse) = answer.setBodyDelay(400, TimeUnit.MILLISECONDS)

    private fun searchAnswer(id: String) =
        MockResponse().setBody("""{"tracks":{"items":[${trackJson(id)}]},"albums":{},"playlists":{}}""")

    private suspend fun TestScope.signedIn(): SpotifyViewModel {
        env = TestEnv(server, this)
        env.signInVia()
        val player = LocalSpotifyPlayer(LocalSpotifyPlayerTest.FakeSource(access = false))
        val vm = SpotifyViewModel(env.auth, env.api, player, env.config)
        models += vm
        vm.await { it.isSignedIn && !it.isLoading }
        return vm
    }

    @Test
    fun eachRefusal_hasItsOwnLine_oneRetry_andNoLoop() = runTest {
        val vm = signedIn()
        val lines = listOf(401, 403, 404, 429, 502).map { code ->
            val before = spotify.timesAsked(FakeSpotify.PLAY)
            spotify.answers[FakeSpotify.PLAY] = { status(code) }
            vm.playTrack(song)
            vm.await { it.message != null }
            assertTrue(vm.uiState.value.canRetry)
            letAnswersArrive()
            // A 401 is asked once more, with a new token.
            assertEquals(if (code == 401) 2 else 1, spotify.timesAsked(FakeSpotify.PLAY) - before)
            env.steadyMs.addAndGet(60_000)
            vm.uiState.value.message.also { vm.dismissMessage() }
        }
        assertEquals(5, lines.toSet().size)
        assertTrue(lines[1].orEmpty().contains("Premium"))
        assertEquals(SpotifyViewModel.NO_ACTIVE_LOCAL_PLAYER, lines[2])
    }

    @Test
    fun withoutAnAnswer_saysSo() = runTest {
        val vm = signedIn()
        spotify.answers[FakeSpotify.PLAY] =
            { MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST) }
        vm.playTrack(song)
        vm.await { it.message == "Spotify did not answer. Check the connection." && it.canRetry }
    }

    @Test
    fun retry_doesTheSameOnceMore_andTheLineGoes() = runTest {
        val vm = signedIn()
        spotify.answers[FakeSpotify.PLAY] = { status(502) }
        vm.playTrack(song)
        vm.await { it.canRetry }
        spotify.answers.remove(FakeSpotify.PLAY)
        vm.retry()
        assertNull(vm.uiState.value.message)
        letAnswersArrive()
        assertEquals(2, spotify.timesAsked(FakeSpotify.PLAY))
        assertNull(vm.uiState.value.message)
        vm.retry()
        letAnswersArrive()
        assertEquals(2, spotify.timesAsked(FakeSpotify.PLAY))
    }

    @Test
    fun aRefusedPoll_isSaidOnce_andNotAskedAgain() = runTest {
        val vm = signedIn()
        val before = spotify.timesAsked(FakeSpotify.PLAYING)
        spotify.answers[FakeSpotify.PLAYING] = { status(403) }
        vm.start()
        advanceTimeBy(5_500)
        vm.await { it.message != null }
        vm.dismissMessage()
        repeat(20) {
            advanceTimeBy(5_000)
            letAnswersArrive(20)
        }
        assertNull(vm.uiState.value.message)
        assertEquals(before + 1, spotify.timesAsked(FakeSpotify.PLAYING))
        vm.stop()
    }

    @Test
    fun aRefusedPoll_isSaidLater_whenAnotherLineIsInTheWay() = runTest {
        val vm = signedIn()
        spotify.answers[FakeSpotify.SEARCH] = { status(502) }
        vm.updateSearchQuery("a")
        vm.submitSearch()
        vm.await { it.message != null }
        spotify.answers[FakeSpotify.PLAYING] = { status(403) }
        spotify.asked.clear()
        vm.start()
        advanceTimeBy(5_500)
        while (FakeSpotify.PLAYING !in spotify.asked) letAnswersArrive(5)
        letAnswersArrive()
        assertEquals(SpotifyNoticeTopic.SEARCH, vm.uiState.value.noticeTopic)
        vm.dismissMessage()
        assertEquals(SpotifyNoticeTopic.POLL, vm.uiState.value.noticeTopic)
        vm.dismissMessage()
        assertNull(vm.uiState.value.message)
        vm.stop()
    }

    @Test
    fun aPollThatWorksAgain_takesItsLineBack() = runTest {
        val vm = signedIn()
        spotify.answers[FakeSpotify.PLAYING] = { status(502) }
        vm.start()
        advanceTimeBy(5_500)
        vm.await { it.message != null }
        spotify.answers[FakeSpotify.PLAYING] = { playingJson("t1", playing = true) }
        advanceTimeBy(11_000)
        vm.await { it.nowPlaying != null && it.message == null }
        vm.stop()
    }

    @Test
    fun aListThatFails_isMarked_andTheOthersAreThere() = runTest {
        spotify.answers[FakeSpotify.PLAYLISTS] = { status(500) }
        val vm = signedIn()
        assertEquals(setOf(SpotifyList.PLAYLISTS), vm.uiState.value.failedLists)
        assertTrue(vm.uiState.value.canRetry)
        spotify.answers[FakeSpotify.PLAYLISTS] =
            { MockResponse().setBody("""{"items":[{"id":"p1","name":"Mix","uri":"spotify:playlist:p1"}]}""") }
        vm.retry()
        vm.await { it.playlists.size == 1 && !it.isLoading }
        assertTrue(vm.uiState.value.failedLists.isEmpty())
        assertNull(vm.uiState.value.message)
    }

    @Test
    fun aRateLimit_stopsTheRestOfTheLoading() = runTest {
        spotify.answers[FakeSpotify.PLAYING] = { status(429).addHeader("Retry-After", "7") }
        val vm = signedIn()
        assertEquals(0, spotify.timesAsked(FakeSpotify.PLAYLISTS))
        assertEquals("Spotify wants a pause. Try again in 0:07.", vm.uiState.value.message)
        assertEquals(SpotifyList.entries.toSet(), vm.uiState.value.failedLists)
    }

    @Test
    fun aWait_stopsEveryCall_untilItIsOver() = runTest {
        val vm = signedIn()
        spotify.answers[FakeSpotify.SEARCH] = { status(429).addHeader("Retry-After", "42") }
        vm.updateSearchQuery("a")
        vm.submitSearch()
        vm.await { it.mustWait && it.canRetry }
        assertEquals("Spotify wants a pause. Try again in 0:42.", vm.uiState.value.message)
        spotify.answers.remove(FakeSpotify.SEARCH)
        spotify.asked.clear()

        env.steadyMs.addAndGet(41_000)
        val presses = listOf<() -> Unit>(
            vm::togglePlayPause,
            vm::skipNext,
            vm::skipPrevious,
            { vm.seekTo(1_000) },
            { vm.playTrack(song) },
            { vm.addToQueue(song) },
            { vm.toggleLike(song) },
            vm::submitSearch,
            vm::refreshQueue,
            vm::loadBrowse,
            { vm.openAlbum(SpotifyAlbum("a1", "Album", "Artist", "spotify:album:a1")) },
            vm::retry,
        )
        presses.forEach { press ->
            press()
            letAnswersArrive(50)
            assertEquals("Spotify wants a pause. Try again in 0:01.", vm.uiState.value.message)
            assertTrue(vm.uiState.value.mustWait)
        }
        assertEquals(emptyList<String>(), spotify.asked.toList())

        env.steadyMs.addAndGet(1_000)
        assertEquals(0L, vm.waitLeftSeconds())
        vm.skipNext()
        letAnswersArrive()
        assertTrue("POST /v1/me/player/next" in spotify.asked)
        assertFalse(vm.uiState.value.mustWait)
    }

    @Test
    fun aSignInThatEnds_saysSo_withoutARetry() = runTest {
        val vm = signedIn()
        spotify.answers[FakeSpotify.PLAY] = { status(401) }
        spotify.answers["POST ${FakeSpotify.TOKEN}"] = { status(400).setBody("""{"error":"invalid_grant"}""") }
        vm.playTrack(song)
        vm.await { it.auth == SpotifyAuthState.SignedOut && it.message == SpotifyViewModel.SIGN_IN_ENDED }
        letAnswersArrive()
        assertEquals(SpotifyViewModel.SIGN_IN_ENDED, vm.uiState.value.message)
        assertFalse(vm.uiState.value.canRetry)
    }

    @Test
    fun signOutWhileAListLoads_leavesNothingBehind() = runTest {
        val vm = signedIn()
        spotify.answers[FakeSpotify.PLAYLISTS] =
            { slow(MockResponse().setBody("""{"items":[{"id":"p1","name":"Mix","uri":"spotify:playlist:p1"}]}""")) }
        vm.loadBrowse()
        letAnswersArrive(100)
        vm.signOut()
        vm.await { it.auth == SpotifyAuthState.SignedOut }
        letAnswersArrive(800)
        val state = vm.uiState.value
        assertTrue(state.playlists.isEmpty())
        assertFalse(state.isLoading)
        assertNull(state.message)
    }

    @Test
    fun aLateSearch_doesNotReplaceTheNewOne() = runTest {
        val vm = signedIn()
        spotify.answers[FakeSpotify.SEARCH] = { slow(searchAnswer("old")) }
        vm.updateSearchQuery("old")
        vm.submitSearch()
        letAnswersArrive(100)
        spotify.answers[FakeSpotify.SEARCH] = { searchAnswer("new") }
        vm.updateSearchQuery("new")
        vm.submitSearch()
        vm.await { it.hasSearched }
        letAnswersArrive(800)
        assertEquals("new", vm.uiState.value.searchedQuery)
        assertEquals(listOf("new"), vm.uiState.value.searchResults.tracks.map { it.id })
    }

    @Test
    fun aSearchThatWasCleared_staysEmpty() = runTest {
        val vm = signedIn()
        spotify.answers[FakeSpotify.SEARCH] = { slow(searchAnswer("old")) }
        vm.updateSearchQuery("old")
        vm.submitSearch()
        letAnswersArrive(100)
        vm.updateSearchQuery("")
        letAnswersArrive(800)
        assertFalse(vm.uiState.value.hasSearched)
        assertFalse(vm.uiState.value.isSearching)
        assertTrue(vm.uiState.value.searchResults.isEmpty)
    }

    @Test
    fun songsThatCannotBeRead_areNotAnEmptyPlaylist() = runTest {
        val vm = signedIn()
        spotify.answers["GET /v1/playlists/p1/items"] = { status(502) }
        vm.openPlaylist(SpotifyPlaylist("p1", "Mix", "spotify:playlist:p1", trackCount = 2))
        vm.await { it.openCollection?.failed == true && it.canRetry }
        vm.closeCollection()
        assertNull(vm.uiState.value.openCollection)
        assertNull(vm.uiState.value.message)
    }

    @Test
    fun aSecondCommand_waitsForTheFirst() = runTest {
        val vm = signedIn()
        spotify.answers[FakeSpotify.PLAY] = { status(204).setHeadersDelay(400, TimeUnit.MILLISECONDS) }
        vm.playTrack(song)
        vm.skipNext()
        letAnswersArrive(200)
        assertFalse("POST /v1/me/player/next" in spotify.asked)
        letAnswersArrive(800)
        assertTrue("POST /v1/me/player/next" in spotify.asked)
    }

    @Test
    fun aSongAddedToTheQueue_isMarked_untilItIsNoLongerThere() = runTest {
        val vm = signedIn()
        vm.addToQueue(song)
        vm.await { song.uri in it.queuedUris && !it.isQueueLoading }
        letAnswersArrive()
        // Spotify had not listed it yet. It took the song, so the mark stays.
        assertTrue(song.uri in vm.uiState.value.queuedUris)
        vm.refreshQueue()
        vm.await { it.queuedUris.isEmpty() }
    }

    @Test
    fun theMarkOfAQueuedSong_goes_whenItPlays() = runTest {
        spotify.answers[FakeSpotify.PLAYING] = { playingJson("other", playing = true) }
        val vm = signedIn()
        vm.addToQueue(song)
        vm.await { song.uri in it.queuedUris && !it.isQueueLoading }
        spotify.answers[FakeSpotify.PLAYING] = { playingJson(song.id, playing = true) }
        vm.start()
        advanceTimeBy(5_500)
        vm.await { it.nowPlaying?.track?.uri == song.uri && it.queuedUris.isEmpty() }
        vm.stop()
    }

    private fun songNamed(id: String) = song.copy(id = id, uri = "spotify:track:$id")

    @Test
    fun twoSongsAddedQuickly_areBothMarked_andAFailedReadKeepsTheMarks() = runTest {
        val vm = signedIn()
        val songs = listOf(songNamed("a"), songNamed("b"))
        spotify.answers[FakeSpotify.QUEUE] = { slow(MockResponse().setBody("""{"queue":[]}""")) }
        songs.forEach(vm::addToQueue)
        vm.await { it.pendingQueueUris.isEmpty() && !it.isQueueLoading }
        assertEquals(songs.map { it.uri }.toSet(), vm.uiState.value.queuedUris)

        spotify.answers[FakeSpotify.QUEUE] = { status(502) }
        vm.refreshQueue()
        vm.await { it.noticeTopic == SpotifyNoticeTopic.QUEUE }
        assertEquals(songs.map { it.uri }.toSet(), vm.uiState.value.queuedUris)
    }

    @Test
    fun aSongThatPlaysBeforeTheQueueIsRead_isNotMarkedAgain() = runTest {
        spotify.answers[FakeSpotify.PLAYING] = { playingJson("other", playing = true) }
        val vm = signedIn()
        vm.start()
        val songs = listOf("a", "b", "c").map(::songNamed)
        spotify.answers[FakeSpotify.QUEUE] =
            { MockResponse().setBody("""{"queue":[]}""").setBodyDelay(1, TimeUnit.SECONDS) }
        songs.forEach { added ->
            vm.addToQueue(added)
            vm.await { added.uri in it.queuedUris }
        }
        spotify.answers[FakeSpotify.PLAYING] = { playingJson("b", playing = true) }
        advanceTimeBy(5_500)
        vm.await { it.nowPlaying?.track?.uri == songs[1].uri }
        vm.await { !it.isQueueLoading }
        assertEquals("a and b are over", setOf(songs[2].uri), vm.uiState.value.queuedUris)
        vm.stop()
    }
}
