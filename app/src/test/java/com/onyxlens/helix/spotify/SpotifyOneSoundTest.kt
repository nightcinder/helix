package com.onyxlens.helix.spotify

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** One sound at a time, between Spotify and the videos in Helix. */
@OptIn(ExperimentalCoroutinesApi::class)
class SpotifyOneSoundTest {
    private val spotify = FakeSpotify()
    private lateinit var server: MockWebServer
    private val models = mutableListOf<SpotifyViewModel>()
    private val song = SpotifyTrack("t1", "Song", "Artist", "spotify:track:t1")

    /** What happened to the videos, and the requests that matter between it. */
    private val events = CopyOnWriteArrayList<String>()
    private val videos = VideoSound { events += "videoPauses" }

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
        val env = TestEnv(server, this)
        env.signInVia()
        val vm = model(env, LocalSpotifyPlayerTest.FakeSource(access = false))
        vm.await { it.isSignedIn && !it.isLoading }
        spotify.asked.clear()
        return vm
    }

    private fun model(env: TestEnv, source: LocalSessionSource): SpotifyViewModel =
        SpotifyViewModel(env.auth, env.api, LocalSpotifyPlayer(source), env.config).also {
            it.video = videos
            models += it
        }

    private fun playsElsewhere() {
        spotify.answers[FakeSpotify.PLAYING] = { playingJson("t1", playing = true) }
    }

    private fun answerPlay(code: Int = 204) {
        spotify.answers[FakeSpotify.PLAY] = {
            events += "play"
            status(code)
        }
    }

    @Test
    fun videoStart_asksWhatPlaysElsewhere_andPausesIt() = runTest {
        val vm = signedIn()
        playsElsewhere()
        vm.pauseIfPlaying()
        letAnswersArrive()
        assertEquals(1, spotify.timesAsked(FakeSpotify.PAUSE))
        assertTrue(spotify.asked.indexOf(FakeSpotify.PLAYING) < spotify.asked.indexOf(FakeSpotify.PAUSE))
        assertNull(vm.uiState.value.message)
    }

    @Test
    fun videoStart_withNothingPlaying_pausesNothing_andKeepsAnOtherNotice() = runTest {
        val vm = signedIn()
        answerPlay(502)
        vm.playTrack(song)
        vm.await { it.message != null }
        val before = vm.uiState.value.message
        vm.pauseIfPlaying()
        letAnswersArrive()
        assertEquals(0, spotify.timesAsked(FakeSpotify.PAUSE))
        assertEquals(before, vm.uiState.value.message)
    }

    @Test
    fun refusedPause_isSaidOnTheSpotifyPage_andRetryPauses() = runTest {
        val vm = signedIn()
        playsElsewhere()
        spotify.answers[FakeSpotify.PAUSE] = { status(403) }
        vm.pauseIfPlaying()
        vm.await { it.noticeTopic == SpotifyNoticeTopic.VIDEO && it.canRetry }
        assertTrue(vm.uiState.value.message.orEmpty().startsWith("Spotify could not be paused for the video."))

        spotify.answers.remove(FakeSpotify.PAUSE)
        vm.retry()
        letAnswersArrive()
        assertEquals(2, spotify.timesAsked(FakeSpotify.PAUSE))
        assertNull(vm.uiState.value.message)
    }

    @Test
    fun aPauseRefusedForTooManyCalls_saysThatItHasToWait() = runTest {
        val vm = signedIn()
        playsElsewhere()
        spotify.answers[FakeSpotify.PAUSE] = { status(429) }
        vm.pauseIfPlaying()
        vm.await { it.noticeTopic == SpotifyNoticeTopic.VIDEO }
        assertTrue(vm.uiState.value.mustWait)
    }

    @Test
    fun pauseWithoutAnswer_isSaid_alsoWhenTheQuestionGotNone() = runTest {
        val vm = signedIn()
        val gone = { MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST) }
        spotify.answers[FakeSpotify.PLAYING] = gone
        spotify.answers[FakeSpotify.PAUSE] = gone
        vm.pauseIfPlaying()
        vm.await { it.noticeTopic == SpotifyNoticeTopic.VIDEO }
        assertTrue(vm.uiState.value.message.orEmpty().contains("did not answer"))
    }

    @Test
    fun noPlayerAnywhere_isNotAFailure() = runTest {
        val vm = signedIn()
        playsElsewhere()
        spotify.answers[FakeSpotify.PAUSE] = { status(404) }
        vm.pauseIfPlaying()
        letAnswersArrive()
        assertEquals(1, spotify.timesAsked(FakeSpotify.PAUSE))
        assertNull(vm.uiState.value.message)
    }

    @Test
    fun appPlayerThatDoesNotTakeThePause_isSaid() = runTest {
        val app = LocalSpotifyPlayerTest.FakeSession(playing = true)
        val stubborn = object : LocalSpotifySession by app {
            override fun pause() = error("gone")
        }
        val env = TestEnv(server, this, clientId = "")
        val vm = model(env, LocalSpotifyPlayerTest.FakeSource(session = stubborn))
        vm.pauseIfPlaying()
        assertEquals(SpotifyNoticeTopic.VIDEO, vm.uiState.value.noticeTopic)
    }

    @Test
    fun playTakenBySpotify_pausesTheVideoAfterwards() = runTest {
        val vm = signedIn()
        answerPlay()
        vm.playTrack(song)
        letAnswersArrive()
        assertEquals(listOf("play", "videoPauses"), events.toList())
    }

    @Test
    fun refusedPlay_leavesTheVideoPlaying_saysWhy_andRetryPausesIt() = runTest {
        val vm = signedIn()
        answerPlay(403)
        vm.playTrack(song)
        vm.await { it.noticeTopic == SpotifyNoticeTopic.PLAYBACK }
        assertEquals(listOf("play"), events.toList())

        answerPlay()
        vm.retry()
        letAnswersArrive()
        assertEquals(listOf("play", "play", "videoPauses"), events.toList())
    }

    @Test
    fun playAndPausePressedFast_endLikePressedSlowly_withBothStopped() = runTest {
        spotify.answers[FakeSpotify.PLAYING] = { playingJson("t1", playing = false) }
        val vm = signedIn()
        val answer = CountDownLatch(1)
        spotify.answers[FakeSpotify.PLAY] = {
            answer.await(5, TimeUnit.SECONDS)
            status(204)
        }
        vm.togglePlayPause()
        vm.togglePlayPause()
        answer.countDown()
        letAnswersArrive()
        assertEquals(1, spotify.timesAsked(FakeSpotify.PAUSE))
        assertEquals(listOf("videoPauses"), events.toList())
    }

    @Test
    fun aSecondSkipThatFails_doesNotTakeBackTheFirst() = runTest {
        spotify.answers[FakeSpotify.PLAYING] = { playingJson("t1", playing = false) }
        val vm = signedIn()
        val answer = CountDownLatch(1)
        spotify.answers[SKIP] = {
            answer.await(5, TimeUnit.SECONDS)
            spotify.answers[SKIP] = { status(502) }
            status(204)
        }
        vm.skipNext()
        vm.skipNext()
        answer.countDown()
        vm.await { it.noticeTopic == SpotifyNoticeTopic.PLAYBACK }
        assertEquals(listOf("videoPauses"), events.toList())

        // Spotify does not show the music yet, but it took the first skip.
        vm.pauseIfPlaying()
        letAnswersArrive()
        assertEquals(1, spotify.timesAsked(FakeSpotify.PAUSE))
    }

    @Test
    fun aPauseForAVideoThatFails_isSaid_alsoWithANewerPressBehindIt() = runTest {
        val vm = signedIn()
        playsElsewhere()
        val answer = CountDownLatch(1)
        spotify.answers[FakeSpotify.PAUSE] = { status(500) }
        spotify.answers[SKIP] = {
            answer.await(5, TimeUnit.SECONDS)
            status(204)
        }
        vm.pauseIfPlaying()
        vm.skipNext()
        vm.await { it.noticeTopic == SpotifyNoticeTopic.VIDEO }
        answer.countDown()
        letAnswersArrive()
        assertEquals(listOf("videoPauses"), events.toList())
        assertNull(vm.uiState.value.message)
    }

    @Test
    fun playStillOnItsWay_isPausedForTheVideo_andARefusalOfThatPauseIsNotNews() = runTest {
        val vm = signedIn()
        spotify.answers[FakeSpotify.PAUSE] = { status(403) }
        vm.playTrack(song)
        vm.pauseIfPlaying()
        letAnswersArrive()
        assertEquals(1, spotify.timesAsked(FakeSpotify.PAUSE))
        assertNull(vm.uiState.value.message)
    }

    @Test
    fun resumeAndSkip_pauseTheVideoToo() = runTest {
        spotify.answers[FakeSpotify.PLAYING] = { playingJson("t1", playing = false) }
        val vm = signedIn()
        vm.togglePlayPause()
        letAnswersArrive()
        assertEquals(listOf("videoPauses"), events.toList())
        events.clear()
        vm.skipNext()
        letAnswersArrive()
        assertEquals(listOf("videoPauses"), events.toList())
    }

    @Test
    fun aSkipThatFailedBeforeAVideo_pausesTheVideoWhenARetryWorks() = runTest {
        val vm = signedIn()
        spotify.answers[SKIP] = { status(502) }
        vm.skipNext()
        vm.await { it.canRetry }
        vm.pauseIfPlaying()
        letAnswersArrive()
        vm.retry()
        letAnswersArrive()
        assertEquals(emptyList<String>(), events.toList())

        spotify.answers.remove(SKIP)
        vm.retry()
        letAnswersArrive()
        assertEquals(listOf("videoPauses"), events.toList())
    }

    @Test
    fun pauseThatFailsWhileAPlayIsOnItsWay_isSaid_whateverFailed() = runTest {
        for (code in listOf(429, 500)) {
            val vm = signedIn()
            spotify.answers[FakeSpotify.PAUSE] = { status(code) }
            vm.playTrack(song)
            vm.pauseIfPlaying()
            vm.await { it.noticeTopic == SpotifyNoticeTopic.VIDEO && it.canRetry }
        }
    }

    @Test
    fun aSkipThatSpotifyDoesNotShowYet_isPausedForTheVideo() = runTest {
        spotify.answers[FakeSpotify.PLAYING] = { playingJson("t1", playing = false) }
        val vm = signedIn()
        // An answer that is back before the video starts would rightly pause the video, so it is held until then.
        val answer = CountDownLatch(1)
        spotify.answers[SKIP] = {
            answer.await(5, TimeUnit.SECONDS)
            status(204)
        }
        vm.skipNext()
        vm.pauseIfPlaying()
        answer.countDown()
        // The pause is the third call in a row, which can take a busy machine longer than the settle time.
        awaitAsked(FakeSpotify.PAUSE)
        letAnswersArrive()
        assertEquals(1, spotify.timesAsked(FakeSpotify.PAUSE))
        assertEquals(emptyList<String>(), events.toList())
    }

    /** Waits for a request that has to come. [letAnswersArrive] is for those that must not. */
    private suspend fun awaitAsked(key: String) = withContext(Dispatchers.Default) {
        withTimeout(5_000) { while (spotify.timesAsked(key) == 0) delay(10) }
    }

    @Test
    fun videoStartedWhilePlayIsOnItsWay_wins() = runTest {
        val vm = signedIn()
        val answer = CountDownLatch(1)
        spotify.answers[FakeSpotify.PLAY] = {
            answer.await(5, TimeUnit.SECONDS)
            status(204)
        }
        vm.playTrack(song)
        vm.pauseIfPlaying()
        answer.countDown()
        letAnswersArrive()
        assertEquals(emptyList<String>(), events.toList())
        assertEquals(1, spotify.timesAsked(FakeSpotify.PAUSE))
        assertTrue(spotify.asked.indexOf(FakeSpotify.PLAY) < spotify.asked.indexOf(FakeSpotify.PAUSE))
    }

    @Test
    fun sameSongPressedAgainAfterTheVideoStarted_isSent_andWins() = runTest {
        val vm = signedIn()
        val answer = CountDownLatch(1)
        spotify.answers[FakeSpotify.PLAY] = {
            answer.await(5, TimeUnit.SECONDS)
            status(204)
        }
        vm.playTrack(song)
        vm.pauseIfPlaying()
        vm.playTrack(song)
        answer.countDown()
        letAnswersArrive()
        assertEquals(2, spotify.timesAsked(FakeSpotify.PLAY))
        val calls = spotify.asked.filter { it == FakeSpotify.PLAY || it == FakeSpotify.PAUSE }
        assertEquals(listOf(FakeSpotify.PLAY, FakeSpotify.PAUSE, FakeSpotify.PLAY), calls)
        assertEquals("videoPauses", events.last())
    }

    @Test
    fun twoVideoStarts_onlyTheNewerAnswerSpeaks() = runTest {
        val vm = signedIn()
        playsElsewhere()
        val answer = CountDownLatch(1)
        spotify.answers[FakeSpotify.PAUSE] = {
            answer.await(5, TimeUnit.SECONDS)
            spotify.answers[FakeSpotify.PAUSE] = { status(204) }
            status(403)
        }
        vm.pauseIfPlaying()
        vm.pauseIfPlaying()
        answer.countDown()
        letAnswersArrive()
        assertEquals(2, spotify.timesAsked(FakeSpotify.PAUSE))
        assertNull(vm.uiState.value.message)
    }

    @Test
    fun switchOff_touchesNeitherSide() = runTest {
        val vm = signedIn()
        vm.setPauseOnVideoStart(false)
        playsElsewhere()
        vm.pauseIfPlaying()
        vm.togglePlayPause()
        letAnswersArrive()
        assertEquals(0, spotify.timesAsked(FakeSpotify.PAUSE))
        assertEquals(emptyList<String>(), events.toList())
    }

    @Test
    fun appPlayer_pausesTheVideoForPlayAndSkip_notForPause() = runTest {
        val app = LocalSpotifyPlayerTest.FakeSession(playing = false)
        val env = TestEnv(server, this, clientId = "")
        val vm = model(env, LocalSpotifyPlayerTest.FakeSource(session = app))
        vm.togglePlayPause()
        assertEquals(listOf("videoPauses"), events.toList())
        vm.togglePlayPause()
        assertEquals(listOf("videoPauses"), events.toList())
        vm.skipNext()
        assertEquals(listOf("videoPauses", "videoPauses"), events.toList())
    }

    @Test
    fun appPlayerThatDoesNotTakePlayOrSkip_leavesTheVideoAlone() = runTest {
        val app = LocalSpotifyPlayerTest.FakeSession(playing = false)
        val gone = object : LocalSpotifySession by app {
            override fun play() = error("gone")
            override fun next() = error("gone")
        }
        val env = TestEnv(server, this, clientId = "")
        val vm = model(env, LocalSpotifyPlayerTest.FakeSource(session = gone))
        vm.togglePlayPause()
        vm.skipNext()
        assertEquals(emptyList<String>(), events.toList())
    }

    @Test
    fun withoutAPlayer_nothingPausesTheVideo() = runTest {
        val env = TestEnv(server, this, clientId = "")
        val vm = model(env, LocalSpotifyPlayerTest.FakeSource(session = null))
        vm.togglePlayPause()
        vm.skipNext()
        assertEquals(emptyList<String>(), events.toList())
    }
}

private const val SKIP = "POST /v1/me/player/next"
