package com.onyxlens.helix.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.onyxlens.helix.auth.InMemoryCryptoStore
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamTelemetry
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.core.terminal.TerminalEvent
import com.onyxlens.helix.spotify.LocalPlaybackSnapshot
import com.onyxlens.helix.spotify.LocalSessionSource
import com.onyxlens.helix.spotify.LocalSpotifyPlayer
import com.onyxlens.helix.spotify.LocalSpotifySession
import com.onyxlens.helix.spotify.SpotifyAuthService
import com.onyxlens.helix.spotify.SpotifyClientConfig
import com.onyxlens.helix.spotify.SpotifyViewModel
import com.onyxlens.helix.spotify.SpotifyWebApi
import com.onyxlens.helix.terminal.TerminalBufferRegistry
import com.onyxlens.helix.terminal.TerminalFrameScheduler
import com.onyxlens.helix.ui.cockpit.CockpitDock
import com.onyxlens.helix.ui.cockpit.EmbeddedMediaHost
import com.onyxlens.helix.ui.cockpit.EmbeddedMediaState
import com.onyxlens.helix.ui.cockpit.LiveStreamStatusChip
import com.onyxlens.helix.ui.cockpit.LocalEmbeddedMediaHost
import com.onyxlens.helix.ui.cockpit.MusicSlot
import com.onyxlens.helix.ui.spatial.UrxrCursorController
import com.onyxlens.helix.ui.spatial.UrxrCursorOverlay
import com.onyxlens.helix.ui.spatial.UrxrExternalCockpit
import com.onyxlens.helix.ui.spotify.LocalSpotifyViewModel
import com.onyxlens.helix.ui.spotify.SpotifyPanel
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.LocalRecompositionObserver
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.stream.LaunchHosts
import com.onyxlens.helix.ui.stream.StreamScreen
import com.onyxlens.helix.ui.terminal.TerminalScreen
import com.onyxlens.helix.ui.theme.HelixTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * UI recomposition isolation tests backed by Robolectric and Compose UI test rules.
 *
 * Each test mutates a high-frequency leaf stream (stream telemetry, URXR cursor position, terminal
 * output frames, or Spotify playback position) and asserts that ancestor panels/tabs do not recompose.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RecompositionIsolationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun newCounter(): MutableMap<String, Int> = mutableMapOf()

    private fun MutableMap<String, Int>.observer(): (String) -> Unit = { tag ->
        this[tag] = (this[tag] ?: 0) + 1
    }

    private fun Map<String, Int>.countOf(tag: String): Int = this[tag] ?: 0

    private fun FakeMoonlightStreamClient.tickTelemetry(fps: Double, rttMs: Int, bitrateKbps: Int) {
        _telemetry.value = StreamTelemetry(fps = fps, rttMs = rttMs, bitrateKbps = bitrateKbps)
        composeRule.waitForIdle()
    }

    @Test
    fun streamTelemetryTicks_recomposeChipLeafOnly_notDockOrLaunchCard() {
        val streamClient = FakeMoonlightStreamClient()
        val viewModel = StreamViewModel(streamClient, FakeClipboardBridge())
        val counts = newCounter()
        val pcs = LaunchHosts(
            hosts = emptyList(),
            pickHere = true,
            loading = false,
            failed = false,
            onRefresh = {},
            onWake = {},
            onShowStream = {},
        )

        composeRule.setContent {
            HelixTheme {
                CompositionLocalProvider(LocalRecompositionObserver provides counts.observer()) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        CockpitDock(
                            streamChipContent = { LiveStreamStatusChip(viewModel.uiState) },
                            onOpenAlerts = {},
                        )
                        StreamScreen(viewModel, launchHosts = { pcs }, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertEquals(1, counts.countOf("CockpitDock"))
        assertEquals(1, counts.countOf("StreamScreen"))
        assertEquals(1, counts.countOf("StreamLaunchCard"))
        assertEquals(1, counts.countOf("LiveStreamStatusChip"))

        // While disconnected, telemetry updates must not recompose launch card, stream panel, or dock.
        repeat(5) { i ->
            streamClient.tickTelemetry(fps = 60.0 + i, rttMs = 2 + i, bitrateKbps = 20_000 + i * 1_000)
        }
        assertEquals(1, counts.countOf("CockpitDock"))
        assertEquals(1, counts.countOf("StreamScreen"))
        assertEquals(1, counts.countOf("StreamLaunchCard"))

        // Switch to connected so LiveStreamStatusChip actively formats fps/rtt; tick telemetry again.
        streamClient._state.value = StreamConnectionState(
            status = StreamConnectionStatus.Connected,
            activeTransport = StreamTransportMode.DIRECT_UDP,
        )
        composeRule.waitForIdle()
        val dockBefore = counts.countOf("CockpitDock")
        val screenBefore = counts.countOf("StreamScreen")
        val chipBefore = counts.countOf("LiveStreamStatusChip")

        for (i in 1..5) {
            streamClient.tickTelemetry(fps = 90.0 + i, rttMs = 3 + i, bitrateKbps = 25_000 + i * 1_000)
        }

        // Leaf status chip updated with latest telemetry, while dock & StreamScreen did not recompose.
        assertEquals(dockBefore, counts.countOf("CockpitDock"))
        assertEquals(screenBefore, counts.countOf("StreamScreen"))
        assertEquals(chipBefore + 5, counts.countOf("LiveStreamStatusChip"))
        composeRule.onNodeWithText("No host · 95 fps · 8 ms").assertIsDisplayed()
    }

    @Test
    fun urxrCursorMovement_doesNotRecomposeExternalCockpitOrCursorHost() {
        val registry = TerminalBufferRegistry(frameScheduler = TerminalFrameScheduler { })
        val workspaceRepo = FakeWorkspaceTreeRepository()
        val terminalViewModel = TerminalViewModel(FakeTerminalTransport(), workspaceRepo, registry)
        val streamViewModel = StreamViewModel(FakeMoonlightStreamClient(), FakeClipboardBridge())
        val workspaceViewModel = WorkspaceViewModel(workspaceRepo)
        val dashboardViewModel = DashboardViewModel(
            authManager = FakeAuthManager(),
            repository = FakeHomelabRepository(),
            displayBackendDetector = DisplayBackendDetector(FakeSpatialProbe()),
        )
        val cursorController = createTestCursorController()
        val counts = newCounter()
        var mediaSlotRecompositions = 0
        val countingMediaHost = countingMediaHost { mediaSlotRecompositions++ }

        composeRule.setContent {
            HelixTheme {
                CompositionLocalProvider(
                    LocalEmbeddedMediaHost provides countingMediaHost,
                    LocalSpotifyViewModel provides null,
                    LocalRecompositionObserver provides counts.observer(),
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        UrxrExternalCockpit(
                            streamViewModel = streamViewModel,
                            terminalViewModel = terminalViewModel,
                            workspaceViewModel = workspaceViewModel,
                            dashboardViewModel = dashboardViewModel,
                            initialMediaOpen = true,
                            mediaHost = countingMediaHost,
                            cursorController = cursorController,
                        )
                        UrxrCursorOverlay(cursorStateFlow = cursorController.state)
                    }
                }
            }
        }
        composeRule.waitForIdle()
        cursorController.moveTo(20f, 20f)
        composeRule.waitForIdle()

        val initialStartX = cursorController.state.value.xPx
        val cockpitBefore = counts.countOf("UrxrExternalCockpit")
        val overlayBefore = counts.countOf("UrxrCursorOverlay")
        val mediaBefore = mediaSlotRecompositions

        repeat(10) {
            cursorController.moveBy(5f, 3f)
            composeRule.waitForIdle()
        }

        assertEquals(initialStartX + 50f, cursorController.state.value.xPx, 0.01f)
        assertTrue(cursorController.state.value.xPx > initialStartX)
        assertEquals(cockpitBefore, counts.countOf("UrxrExternalCockpit"))
        assertEquals(overlayBefore, counts.countOf("UrxrCursorOverlay"))
        assertEquals(mediaBefore, mediaSlotRecompositions)
    }

    private fun countingMediaHost(onCompose: () -> Unit): EmbeddedMediaHost = object : EmbeddedMediaHost {
        override val id: String = "test"
        override val providesOwnVideoSurface: Boolean = false

        @Composable
        override fun isAvailable(): Boolean = true

        @Composable
        override fun hasVideo(): Boolean = false

        @Composable
        override fun Content(state: EmbeddedMediaState, modifier: Modifier) {
            SideEffect(onCompose)
            Box(modifier)
        }
    }

    private fun createTestCursorController(): UrxrCursorController = UrxrCursorController(
        onStreamInput = {},
        onTerminalInput = {},
        onTerminalSpecialKey = {},
    ).apply {
        setViewportSize(1920f, 1080f)
        moveBy(10f, 10f)
    }

    @Test
    fun terminalOutputFrames_doNotRecomposeTabBarActionsChrome() {
        val workspaceRepo = FakeWorkspaceTreeRepository()
        val transport = FakeTerminalTransport()
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val registry = TerminalBufferRegistry(
            defaultScope = scope,
            frameScheduler = TerminalFrameScheduler { },
        )
        val terminalViewModel = TerminalViewModel(transport, workspaceRepo, registry)
        val tabId = terminalViewModel.openHostSshTab(
            TermixHost(id = 1L, name = "workstation", ip = "192.0.2.10"),
        )
        val counts = newCounter()

        composeRule.setContent {
            HelixTheme {
                CompositionLocalProvider(LocalRecompositionObserver provides counts.observer()) {
                    TerminalScreen(viewModel = terminalViewModel, showTabBar = true)
                }
            }
        }
        composeRule.waitForIdle()
        val baselineScreen = counts.countOf("TerminalScreen")
        val baselineViewport = counts.countOf("TerminalViewport")
        assertTrue(baselineScreen >= 1)
        assertTrue(baselineViewport >= 1)

        try {
            for (i in 0..4) {
                scope.launch {
                    transport._events.emit(TerminalEvent.Output(tabId, "output-burst-$i\r\n"))
                }
                composeRule.waitForIdle()
            }
            val rendered = terminalViewModel.uiState.value.renderedSnapshots[tabId]
            assertTrue(rendered != null && rendered.annotated.text.contains("output-burst-4"))
        } finally {
            scope.cancel()
        }

        assertEquals(baselineScreen, counts.countOf("TerminalScreen"))
        assertTrue(counts.countOf("TerminalViewport") > baselineViewport)
    }

    private class SpotifyTestFixture(
        title: String,
        durationMs: Long,
        initialPositionMs: Long,
    ) {
        var positionMs: Long = initialPositionMs
        private val session = object : LocalSpotifySession {
            override fun snapshot() = LocalPlaybackSnapshot(
                title = title,
                artist = "Artist Name",
                album = "Album Name",
                artwork = null,
                isPlaying = true,
                positionMs = positionMs,
                durationMs = durationMs,
            )
            override fun play() = Unit
            override fun pause() = Unit
            override fun next() = Unit
            override fun previous() = Unit
            override fun seekTo(positionMs: Long) { this@SpotifyTestFixture.positionMs = positionMs }
        }
        private val source = object : LocalSessionSource {
            override fun hasNotificationAccess(): Boolean = true
            override fun isSpotifyInstalled(): Boolean = true
            override fun spotifySession(): LocalSpotifySession = session
            override fun addChangeListener(onChange: () -> Unit): () -> Unit = {}
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        private val store = InMemoryCryptoStore()
        private val config = SpotifyClientConfig(buildClientId = "", store = store)
        private val httpClient = OkHttpClient()
        private val auth = SpotifyAuthService(httpClient, store, config, scope)
        private val api = SpotifyWebApi(httpClient, auth)
        val localPlayer = LocalSpotifyPlayer(source)
        val viewModel = SpotifyViewModel(auth, api, localPlayer, config)
    }

    @Test
    fun spotifyProgressTicks_doNotRecomposeBrowseSliceOrMusicSlotHost() {
        val fixture = SpotifyTestFixture("Track One", durationMs = 200_000L, initialPositionMs = 1_000L)
        val browseEmissions = mutableListOf<Any>()
        val collectJob = fixture.scope.launch {
            fixture.viewModel.uiState.map { it.withoutPlaybackState() }.distinctUntilChanged().collect {
                browseEmissions += it
            }
        }
        val counts = newCounter()

        try {
            composeRule.setContent {
                HelixTheme {
                    CompositionLocalProvider(LocalRecompositionObserver provides counts.observer()) {
                        MusicSlot(spotifyViewModel = fixture.viewModel)
                    }
                }
            }
            composeRule.waitForIdle()
            val baselineSlot = counts.countOf("MusicSlot")
            val baselineCard = counts.countOf("MusicLocalPlaybackCard")
            val baselineProgress = counts.countOf("MusicLocalProgressLeaf")
            val baselineBrowse = browseEmissions.size

            for (sec in 2..6) {
                fixture.positionMs = sec * 1_000L
                fixture.localPlayer.refresh()
                composeRule.waitForIdle()
            }

            assertEquals(baselineSlot, counts.countOf("MusicSlot"))
            assertEquals(baselineCard, counts.countOf("MusicLocalPlaybackCard"))
            assertEquals(baselineProgress, counts.countOf("MusicLocalProgressLeaf"))
            assertEquals(baselineBrowse, browseEmissions.size)
            composeRule.onNodeWithText("Track One").assertIsDisplayed()
            composeRule.onNode(
                hasProgressBarRangeInfo(
                    ProgressBarRangeInfo(current = 6_000f / 200_000f, range = 0f..1f),
                ),
            ).assertIsDisplayed()
        } finally {
            collectJob.cancel()
            fixture.scope.cancel()
        }
    }

    @Test
    fun spotifyPanel_updatesProgressTextOnTicks() {
        val fixture = SpotifyTestFixture("Synth Track", durationMs = 120_000L, initialPositionMs = 1_000L)
        val counts = newCounter()

        try {
            composeRule.setContent {
                HelixTheme {
                    CompositionLocalProvider(LocalRecompositionObserver provides counts.observer()) {
                        SpotifyPanel(viewModel = fixture.viewModel, onClose = {})
                    }
                }
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("0:01").assertIsDisplayed()
            val baselinePanel = counts.countOf("SpotifyPanel")
            val baselineProgress = counts.countOf("NowPlayingProgressRow")

            fixture.positionMs = 5_000L
            fixture.localPlayer.refresh()
            composeRule.waitForIdle()

            composeRule.onNodeWithText("0:05").assertIsDisplayed()
            assertEquals(baselinePanel, counts.countOf("SpotifyPanel"))
            assertEquals(baselineProgress + 1, counts.countOf("NowPlayingProgressRow"))
        } finally {
            fixture.scope.cancel()
        }
    }
}
