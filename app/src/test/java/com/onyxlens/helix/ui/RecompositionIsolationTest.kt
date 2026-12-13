package com.onyxlens.helix.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.onyxlens.helix.auth.InMemoryCryptoStore
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamTelemetry
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.core.model.TermixHost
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
import com.onyxlens.helix.ui.state.DashboardUiState
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.stream.StreamScreen
import com.onyxlens.helix.ui.terminal.TerminalScreen
import com.onyxlens.helix.ui.theme.HelixTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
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

    @Test
    fun streamTelemetryTicks_recomposeChipLeafOnly_notDockOrLaunchCard() {
        val streamClient = FakeMoonlightStreamClient()
        val viewModel = StreamViewModel(streamClient, FakeClipboardBridge())

        var hostRecompositions = 0
        var dockSlotRecompositions = 0
        var launchPickerRecompositions = 0

        composeRule.setContent {
            HelixTheme {
                SideEffect { hostRecompositions++ }
                CockpitDock(
                    streamChipContent = { LiveStreamStatusChip(viewModel.uiState) },
                    terminalSelected = false,
                    onToggleTerminal = {},
                    workspaceSelected = false,
                    onToggleWorkspace = {},
                    alertCount = 0,
                    hasCriticalAlerts = false,
                    onOpenAlerts = {},
                    overflow = { SideEffect { dockSlotRecompositions++ } },
                )
                StreamScreen(
                    viewModel = viewModel,
                    hostPicker = { SideEffect { launchPickerRecompositions++ } },
                )
            }
        }
        composeRule.waitForIdle()
        assertEquals(1, hostRecompositions)
        assertEquals(1, dockSlotRecompositions)
        assertEquals(1, launchPickerRecompositions)

        // While disconnected, telemetry updates must not recompose launch card or dock chrome.
        for (i in 1..5) {
            streamClient._telemetry.value = StreamTelemetry(
                fps = 60.0 + i,
                rttMs = 2 + i,
                bitrateKbps = 20_000 + i * 1_000,
            )
            composeRule.waitForIdle()
        }
        assertEquals(1, hostRecompositions)
        assertEquals(1, dockSlotRecompositions)
        assertEquals(1, launchPickerRecompositions)

        // Switch to connected so LiveStreamStatusChip actively formats fps/rtt; tick telemetry again.
        streamClient._state.value = StreamConnectionState(
            status = StreamConnectionStatus.Connected,
            activeTransport = StreamTransportMode.DIRECT_UDP,
        )
        composeRule.waitForIdle()
        val dockBeforeTicks = dockSlotRecompositions
        val hostBeforeTicks = hostRecompositions

        for (i in 1..5) {
            streamClient._telemetry.value = StreamTelemetry(
                fps = 90.0 + i,
                rttMs = 3 + i,
                bitrateKbps = 25_000 + i * 1_000,
            )
            composeRule.waitForIdle()
        }

        // Leaf status chip updated with latest telemetry, while dock overflow & host did not recompose.
        composeRule.onNodeWithText("No host · 95 fps · 8 ms").assertIsDisplayed()
        assertEquals(dockBeforeTicks, dockSlotRecompositions)
        assertEquals(hostBeforeTicks, hostRecompositions)
    }

    @Test
    fun urxrCursorMovement_doesNotRecomposeExternalCockpitOrCursorHost() {
        val registry = TerminalBufferRegistry(frameScheduler = TerminalFrameScheduler { })
        val workspaceRepo = FakeWorkspaceTreeRepository()
        val terminalViewModel = TerminalViewModel(FakeTerminalTransport(), workspaceRepo, registry)
        val streamViewModel = StreamViewModel(FakeMoonlightStreamClient(), FakeClipboardBridge())
        val workspaceViewModel = WorkspaceViewModel(workspaceRepo)
        val dashboardFlow = MutableStateFlow(DashboardUiState())
        val cursorController = UrxrCursorController(
            onStreamInput = {},
            onTerminalInput = {},
            onTerminalSpecialKey = {},
        ).apply {
            setViewportSize(1920f, 1080f)
            moveBy(10f, 10f)
        }
        var parentRecompositions = 0
        var overlayHostRecompositions = 0
        var mediaSlotRecompositions = 0
        val countingMediaHost = countingMediaHost { mediaSlotRecompositions++ }

        composeRule.setContent {
            HelixTheme {
                SideEffect { parentRecompositions++ }
                CompositionLocalProvider(
                    LocalEmbeddedMediaHost provides countingMediaHost,
                    LocalSpotifyViewModel provides null,
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        UrxrExternalCockpit(
                            streamViewModel = streamViewModel,
                            terminalViewModel = terminalViewModel,
                            workspaceViewModel = workspaceViewModel,
                            dashboardUiState = dashboardFlow,
                            initialMediaOpen = true,
                            mediaHost = countingMediaHost,
                            cursorController = cursorController,
                        )
                        Box(modifier = Modifier.fillMaxSize()) {
                            SideEffect { overlayHostRecompositions++ }
                            UrxrCursorOverlay(cursorStateFlow = cursorController.state)
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        cursorController.moveTo(20f, 20f)
        composeRule.waitForIdle()

        val initialStartX = cursorController.state.value.xPx
        val parentBefore = parentRecompositions
        val overlayBefore = overlayHostRecompositions
        val mediaBefore = mediaSlotRecompositions

        repeat(10) {
            cursorController.moveBy(5f, 3f)
            composeRule.waitForIdle()
        }

        assertEquals(initialStartX + 50f, cursorController.state.value.xPx, 0.01f)
        assertTrue(cursorController.state.value.xPx > initialStartX)
        assertEquals(parentBefore, parentRecompositions)
        assertEquals(overlayBefore, overlayHostRecompositions)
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

        var tabBarActionsRecompositions = 0

        composeRule.setContent {
            HelixTheme {
                TerminalScreen(
                    viewModel = terminalViewModel,
                    showTabBar = true,
                    tabBarActions = { SideEffect { tabBarActionsRecompositions++ } },
                )
            }
        }
        composeRule.waitForIdle()
        val baselineActionsRecompositions = tabBarActionsRecompositions
        assertTrue(baselineActionsRecompositions >= 1)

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

        assertEquals(baselineActionsRecompositions, tabBarActionsRecompositions)
    }

    @Test
    fun spotifyProgressTicks_doNotRecomposeBrowseSliceOrMusicSlotHost() {
        var currentPositionMs = 1_000L
        var currentTitle = "Track One"
        val mutableSession = object : LocalSpotifySession {
            override fun snapshot() = LocalPlaybackSnapshot(
                title = currentTitle,
                artist = "Artist Name",
                album = "Album Name",
                artwork = null,
                isPlaying = true,
                positionMs = currentPositionMs,
                durationMs = 200_000L,
            )
            override fun play() = Unit
            override fun pause() = Unit
            override fun next() = Unit
            override fun previous() = Unit
            override fun seekTo(positionMs: Long) { currentPositionMs = positionMs }
        }
        val source = object : LocalSessionSource {
            override fun hasNotificationAccess(): Boolean = true
            override fun isSpotifyInstalled(): Boolean = true
            override fun spotifySession(): LocalSpotifySession = mutableSession
            override fun addChangeListener(onChange: () -> Unit): () -> Unit = {}
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val store = InMemoryCryptoStore()
        val config = SpotifyClientConfig(buildClientId = "", store = store)
        val httpClient = OkHttpClient()
        val auth = SpotifyAuthService(httpClient, store, config, scope)
        val api = SpotifyWebApi(httpClient, auth)
        val localPlayer = LocalSpotifyPlayer(source)
        val vm = SpotifyViewModel(auth, api, localPlayer, config)

        val browseEmissions = mutableListOf<Any>()
        val collectJob = scope.launch {
            vm.uiState.map { it.withoutPlaybackState() }.distinctUntilChanged().collect {
                browseEmissions += it
            }
        }

        var slotHostRecompositions = 0
        try {
            composeRule.setContent {
                HelixTheme {
                    SideEffect { slotHostRecompositions++ }
                    MusicSlot(spotifyViewModel = vm)
                }
            }
            composeRule.waitForIdle()
            val baselineSlotHost = slotHostRecompositions
            val baselineBrowseEmissions = browseEmissions.size

            for (sec in 2..6) {
                currentPositionMs = sec * 1_000L
                localPlayer.refresh()
                composeRule.waitForIdle()
            }

            assertEquals(baselineSlotHost, slotHostRecompositions)
            assertEquals(baselineBrowseEmissions, browseEmissions.size)
            composeRule.onNodeWithText("Track One").assertIsDisplayed()
        } finally {
            collectJob.cancel()
            scope.cancel()
        }
    }

    @Test
    fun spotifyPanel_updatesProgressTextOnTicks() {
        var currentPositionMs = 1_000L
        val mutableSession = object : LocalSpotifySession {
            override fun snapshot() = LocalPlaybackSnapshot(
                title = "Synth Track",
                artist = "Helix",
                album = "Live",
                artwork = null,
                isPlaying = true,
                positionMs = currentPositionMs,
                durationMs = 120_000L,
            )
            override fun play() = Unit
            override fun pause() = Unit
            override fun next() = Unit
            override fun previous() = Unit
            override fun seekTo(positionMs: Long) { currentPositionMs = positionMs }
        }
        val source = object : LocalSessionSource {
            override fun hasNotificationAccess(): Boolean = true
            override fun isSpotifyInstalled(): Boolean = true
            override fun spotifySession(): LocalSpotifySession = mutableSession
            override fun addChangeListener(onChange: () -> Unit): () -> Unit = {}
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val store = InMemoryCryptoStore()
        val config = SpotifyClientConfig(buildClientId = "", store = store)
        val httpClient = OkHttpClient()
        val auth = SpotifyAuthService(httpClient, store, config, scope)
        val api = SpotifyWebApi(httpClient, auth)
        val localPlayer = LocalSpotifyPlayer(source)
        val vm = SpotifyViewModel(auth, api, localPlayer, config)

        try {
            composeRule.setContent {
                HelixTheme {
                    SpotifyPanel(viewModel = vm, onClose = {})
                }
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("0:01").assertIsDisplayed()

            currentPositionMs = 5_000L
            localPlayer.refresh()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("0:05").assertIsDisplayed()
        } finally {
            scope.cancel()
        }
    }
}
