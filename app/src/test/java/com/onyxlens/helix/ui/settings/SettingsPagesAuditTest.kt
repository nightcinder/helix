package com.onyxlens.helix.ui.settings

import com.onyxlens.helix.BuildConfig
import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.core.model.AuthentikConfig
import com.onyxlens.helix.core.model.StreamCodec
import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamResolution
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.stream.MoonlightStreamClient
import com.onyxlens.helix.spotify.SpotifyAuthState
import com.onyxlens.helix.stream.EV_STARTED
import com.onyxlens.helix.stream.Harness
import com.onyxlens.helix.ui.FakeClipboardBridge
import com.onyxlens.helix.ui.FakeMoonlightStreamClient
import com.onyxlens.helix.ui.layout.CockpitLayoutMode
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.StreamViewportState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Settings list summaries match used values, stream changes reach or wait, and second window stays synced. */
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsPagesAuditTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun listSummaries_matchUsedValuesAcrossAllSixSections() {
        for (codec in StreamCodec.entries) {
            for (res in StreamResolution.entries) {
                val cfg = StreamConfig(codec = codec, resolution = res)
                assertEquals("${codec.label}, ${res.label.substringBefore(" (")}", streamSummary(cfg))
            }
        }
        val mediaExpected = mapOf<SpotifyAuthState?, String>(
            null to "In the main window",
            SpotifyAuthState.SignedIn to "Spotify connected",
            SpotifyAuthState.NotConfigured to "Spotify not set up",
            SpotifyAuthState.Authorizing to "Spotify is waiting",
            SpotifyAuthState.SignedOut to "Spotify not connected",
            SpotifyAuthState.Failed("err") to "Spotify not connected",
        )
        mediaExpected.forEach { (auth, expected) -> assertEquals(expected, spotifySummary(auth)) }

        val empty = AuthentikConfig("", "", "", "")
        assertEquals("None set", serversSummary(empty))
        val twoSet = empty.copy(
            termixBaseUrl = "https://t.example.com",
            grafanaBaseUrl = "https://g.example.com",
        )
        assertEquals("2 set", serversSummary(twoSet))
        assertEquals(
            "4 set",
            serversSummary(
                AuthentikConfig(
                    authentikBaseUrl = "https://a.example.com",
                    termixBaseUrl = "https://t.example.com",
                    prometheusBaseUrl = "https://p.example.com",
                    grafanaBaseUrl = "https://g.example.com",
                ),
            ),
        )

        assertEquals("Panels", CockpitLayoutMode.PANELS.label)
        assertEquals("Tree", CockpitLayoutMode.TREE.label)

        assertEquals("alice", accountSummary(AuthSessionState(isAuthenticated = true, username = "alice")))
        assertEquals("Signed in", accountSummary(AuthSessionState(isAuthenticated = true, username = null)))
        assertEquals("Not signed in", accountSummary(AuthSessionState(isAuthenticated = false)))
        assertTrue(BuildConfig.VERSION_NAME.isNotBlank())
    }

    @Test
    fun realStreamClient_runningChangeRestartsWithNewConfig_startingWaitsForNextStart() = runTest(dispatcher) {
        val h = Harness(this)
        try {
            val gate = CompletableDeferred<Unit>()
            h.gateway.launchGate = gate
            h.client.connect(h.config)
            runCurrent()
            assertEquals(StreamConnectionStatus.Connecting, h.client.state.value.status)
            assertEquals(
                StreamNow.STARTING,
                streamNow(StreamViewportState(h.client.state.value, h.config)),
            )
            val startingUpdate = h.config.copy(codec = StreamCodec.AV1, resolution = StreamResolution.QHD_1440P)
            h.client.updateConfig(startingUpdate)
            runCurrent()
            assertEquals("no restart while starting", 1, h.gateway.launches)

            gate.complete(Unit)
            runCurrent()
            h.bridge.emit(EV_STARTED)
            runCurrent()
            assertEquals(StreamConnectionStatus.Connected, h.client.state.value.status)
            assertEquals(
                StreamNow.RUNNING,
                streamNow(StreamViewportState(h.client.state.value, h.config)),
            )

            h.gateway.launchGate = null
            val runningUpdate = h.config.copy(
                codec = StreamCodec.H264,
                resolution = StreamResolution.UHD_4K,
                bitrateKbps = StreamResolution.UHD_4K.recommendedBitrateKbps,
                transportMode = StreamTransportMode.DIRECT_UDP,
            )
            h.client.updateConfig(runningUpdate)
            runCurrent()
            assertEquals("restarted right away", 2, h.gateway.launches)
            assertEquals(StreamResolution.UHD_4K.width, h.bridge.startParams?.width)
            assertEquals(StreamResolution.UHD_4K.height, h.bridge.startParams?.height)
        } finally {
            h.close()
        }
    }

    @Test
    fun oldSettingsParity_allRetainedSectionsFieldsAndStreamChoicesPresent() {
        assertEquals(
            listOf("Stream", "Media", "Servers", "Layout", "Account", "About"),
            SettingsSection.entries.map { it.label },
        )
        assertEquals(
            setOf(
                SettingsField.TERMIX,
                SettingsField.AUTHENTIK,
                SettingsField.PROMETHEUS,
                SettingsField.GRAFANA,
                SettingsField.SPOTIFY_ID,
            ),
            SettingsField.entries.toSet(),
        )
        assertEquals(
            listOf(
                StreamTransportMode.AUTO to "Automatic",
                StreamTransportMode.DIRECT_UDP to "Direct",
                StreamTransportMode.TAILNET to "Tailscale",
            ),
            STREAM_PATHS,
        )
        assertEquals(listOf(StreamCodec.HEVC, StreamCodec.AV1, StreamCodec.H264), StreamCodec.entries)
        assertTrue(StreamResolution.entries.size >= 8)
    }

    @Test
    fun clipboardToggle_reachesBridgeImmediatelyWithoutRestartingStream() = runTest(dispatcher) {
        val client = FakeMoonlightStreamClient().apply {
            _state.value = StreamConnectionState(StreamConnectionStatus.Connected, targetHostIp = "192.0.2.20")
        }
        val clipboard = FakeClipboardBridge()
        val vm = StreamViewModel(client, clipboard)
        vm.toggleAutoSyncClipboard(false)
        assertFalse(clipboard.autoSyncEnabled)
        vm.toggleAutoSyncClipboard(true)
        assertTrue(clipboard.autoSyncEnabled)
        assertNull("clipboard toggle does not call updateConfig", client.updatedConfig)
    }

    @Test
    fun realStreamClient_updateConfigForDifferentPcWhileConnected_doesNotHijackStream() = runTest(dispatcher) {
        val h = Harness(this)
        try {
            h.client.connect(h.config)
            runCurrent()
            h.bridge.emit(EV_STARTED)
            runCurrent()
            assertEquals(StreamConnectionStatus.Connected, h.client.state.value.status)
            assertEquals(1, h.gateway.launches)

            val otherPc = h.config.copy(hostIp = "192.0.2.99", codec = StreamCodec.AV1)
            h.client.updateConfig(otherPc)
            runCurrent()
            assertEquals("must not reconnect to another PC", 1, h.gateway.launches)
            assertEquals(h.config.hostIp, h.client.state.value.targetHostIp)
        } finally {
            h.close()
        }
    }

    @Test
    fun secondWindowStreamViewModel_showsRunningStreamConfigInSettingsList() = runTest(dispatcher) {
        val client = FakeMoonlightStreamClient()
        val clipboard = FakeClipboardBridge()
        val mainWindow = StreamViewModel(client, clipboard)
        val detachedWindow = StreamViewModel(client, clipboard)
        val host = TermixHost(id = 1L, name = "desk", ip = "192.0.2.20")

        mainWindow.selectHost(host)
        mainWindow.setCodec(StreamCodec.AV1)
        mainWindow.setResolution(StreamResolution.UHD_4K)
        mainWindow.connect()
        advanceUntilIdle()

        assertEquals(
            "Second window settings list should match the active stream config",
            streamSummary(mainWindow.uiState.value.config),
            streamSummary(detachedWindow.uiState.value.config),
        )
    }

    @Test
    fun rapidStreamChangesWhileUpdateConfigSlow_doNotLoseNewerChoice() = runTest(dispatcher) {
        val firstGate = CompletableDeferred<Unit>()
        var calls = 0
        val backing = FakeMoonlightStreamClient()
        val client = object : MoonlightStreamClient by backing {
            override suspend fun updateConfig(config: StreamConfig) {
                calls++
                if (calls == 1) firstGate.await()
                backing.updatedConfig = config
            }
        }
        val vm = StreamViewModel(client, FakeClipboardBridge())
        vm.setCodec(StreamCodec.AV1)
        vm.setCodec(StreamCodec.H264)
        runCurrent()
        assertEquals(
            "slow first update must not overwrite newer local choice",
            StreamCodec.H264,
            vm.uiState.value.config.codec,
        )

        vm.setResolution(StreamResolution.UHD_4K)
        firstGate.complete(Unit)
        advanceUntilIdle()
        assertEquals(StreamCodec.H264, vm.uiState.value.config.codec)
        assertEquals(StreamResolution.UHD_4K, vm.uiState.value.config.resolution)
        assertEquals(StreamCodec.H264, backing.updatedConfig?.codec)
        assertEquals(StreamResolution.UHD_4K, backing.updatedConfig?.resolution)
    }

    @Test
    fun forgetPairing_isAskedAboutThePcThatIsPicked() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val backing = FakeMoonlightStreamClient()
        val client = object : MoonlightStreamClient by backing {
            override suspend fun forgetPairing(config: StreamConfig) {
                gate.await()
                backing.forgetPairing(config)
            }
        }
        val vm = StreamViewModel(client, FakeClipboardBridge())
        vm.selectHost(TermixHost(id = 1L, name = "desk", ip = "192.0.2.20"))
        vm.requestForgetPairing()
        // Switching to another PC cancels the question for the first one.
        vm.selectHost(TermixHost(id = 2L, name = "nas", ip = "192.0.2.30"))
        assertFalse(vm.uiState.value.confirmingForgetPairing)

        vm.requestForgetPairing()
        vm.confirmForgetPairing()
        runCurrent()
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, backing.forgetPairingCalls)
    }

}
