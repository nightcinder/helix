package com.onyxlens.helix.ui

import android.view.Surface
import com.onyxlens.helix.core.model.AppDiscovery
import com.onyxlens.helix.core.model.ClipboardSource
import com.onyxlens.helix.core.model.ClipboardSyncState
import com.onyxlens.helix.core.model.HostApp
import com.onyxlens.helix.core.model.HostAppCatalog
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.StreamCodec
import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamFailure
import com.onyxlens.helix.core.model.StreamInputEvent
import com.onyxlens.helix.core.model.StreamResolution
import com.onyxlens.helix.core.model.StreamTelemetry
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.stream.ClipboardBridge
import com.onyxlens.helix.core.stream.MoonlightStreamClient
import com.onyxlens.helix.core.stream.PcAnswer
import com.onyxlens.helix.core.stream.StreamStarts
import com.onyxlens.helix.ui.state.AppListStatus
import com.onyxlens.helix.ui.state.StreamViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FakeMoonlightStreamClient : MoonlightStreamClient {
    val _state = MutableStateFlow(StreamConnectionState())
    override val state: StateFlow<StreamConnectionState> = _state.asStateFlow()

    val _telemetry = MutableStateFlow(StreamTelemetry())
    override val telemetry: StateFlow<StreamTelemetry> = _telemetry.asStateFlow()

    override val choices = MutableStateFlow<StreamConfig?>(null)
    override fun choose(config: StreamConfig) {
        choices.value = config
    }

    var lastConnectedConfig: StreamConfig? = null
    var isConnected = false
    var attachedSurface: Surface? = null
    var lastSentInput: StreamInputEvent? = null
    val sentKeys = mutableListOf<StreamInputEvent.Key>()
    var updatedConfig: StreamConfig? = null
    var discovery: suspend () -> AppDiscovery = { AppDiscovery.Unpaired }
    var askedForApps = 0

    override suspend fun discoverApps(config: StreamConfig): AppDiscovery {
        askedForApps++
        return discovery()
    }

    /** Holds every connect until it is completed. As in the real client, one that has begun goes through. */
    var connectGate: CompletableDeferred<Unit>? = null

    override suspend fun connect(config: StreamConfig) {
        withContext(NonCancellable) { connectGate?.await() }
        lastConnectedConfig = config
        isConnected = true
        connects++
        endings.removeFirstOrNull()?.let { return fail(it, "try $connects failed", config.hostIp, session = config) }
        _state.value = StreamConnectionState(
            status = if (keepsConnecting) StreamConnectionStatus.Connecting else StreamConnectionStatus.Connected,
            // As the real client does: a stream that runs has a route, and never "Auto".
            activeTransport = config.transportMode.takeIf { it.inApp } ?: StreamTransportMode.DIRECT_UDP,
            targetHostIp = config.hostIp,
            session = config,
        )
    }

    var connects = 0
    var disconnects = 0
    var refusalAwayFromHome: (String) -> String? = { null }
    var atHome: (suspend () -> Boolean)? = null

    /** The session of [hostIp] ended with this. */
    fun fail(
        failure: StreamFailure,
        message: String,
        hostIp: String = "",
        loginUrl: String? = null,
        session: StreamConfig? = null,
    ) {
        _state.value = StreamConnectionState(
            status = StreamConnectionStatus.Error,
            targetHostIp = hostIp,
            errorMessage = message,
            failure = failure,
            loginUrl = loginUrl,
            session = session,
        )
    }

    override fun awayRefusal(hostIp: String): String? = refusalAwayFromHome(hostIp)

    /** What the client says about a PC that Tailscale cannot reach; true while the device is away. */
    var away = false

    var takesStreams: suspend (StreamConfig) -> Boolean = { true }

    override suspend fun ask(config: StreamConfig): PcAnswer {
        if (takesStreams(config)) return PcAnswer.Ready
        return awayRefusal(config.hostIp)?.takeIf { away }?.let(PcAnswer::NoWay) ?: PcAnswer.Silent
    }

    /** How the next connects end, first one first. Without an entry a connect works. */
    val endings = ArrayDeque<StreamFailure>()

    override fun setAtHomeCheck(atHome: suspend () -> Boolean) {
        this.atHome = atHome
    }

    /** Leaves every start under way, as a PC that hangs does. */
    var keepsConnecting = false

    /** Holds every disconnect until it is completed, as an engine that stops slowly does. */
    var disconnectGate: CompletableDeferred<Unit>? = null

    override suspend fun disconnect() {
        disconnects++
        disconnectGate?.await()
        isConnected = false
        _state.value = StreamConnectionState(status = StreamConnectionStatus.Disconnected)
    }

    override fun attachSurface(surface: Surface) {
        attachedSurface = surface
    }

    override fun detachSurface() {
        attachedSurface = null
    }

    override suspend fun sendInput(event: StreamInputEvent) {
        lastSentInput = event
        if (event is StreamInputEvent.Key) sentKeys += event
    }

    override suspend fun updateConfig(config: StreamConfig) {
        updatedConfig = config
    }

    var forgetPairingCalls = 0

    override suspend fun forgetPairing(config: StreamConfig) {
        forgetPairingCalls++
    }
}

class FakeClipboardBridge : ClipboardBridge {
    val _state = MutableStateFlow(ClipboardSyncState())
    override val state: StateFlow<ClipboardSyncState> = _state.asStateFlow()

    var autoSyncEnabled = false
    var lastPushedText: String? = null
    var lastPastedToTerminalText: String? = null

    override fun setAutoSync(enabled: Boolean) {
        autoSyncEnabled = enabled
        _state.value = _state.value.copy(autoSyncEnabled = enabled)
    }

    override suspend fun pullFromRemote(): Result<String> {
        val text = "Remote desktop clipboard"
        _state.value = _state.value.copy(lastSyncedText = text)
        return Result.success(text)
    }

    override suspend fun pushToRemote(text: String): Result<Unit> {
        lastPushedText = text
        _state.value = _state.value.copy(lastSyncedText = text)
        return Result.success(Unit)
    }

    override suspend fun pasteToActiveTerminal(text: String): Result<Unit> {
        lastPastedToTerminalText = text
        return Result.success(Unit)
    }

    override suspend fun onLocalClipboardChanged(text: String, source: ClipboardSource): Result<Unit> {
        return Result.success(Unit)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class StreamViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var streamClient: FakeMoonlightStreamClient
    private lateinit var clipboardBridge: FakeClipboardBridge
    private lateinit var viewModel: StreamViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        streamClient = FakeMoonlightStreamClient()
        clipboardBridge = FakeClipboardBridge()
        viewModel = StreamViewModel(streamClient, clipboardBridge)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun selectHost_updatesConfigHostIp() = runTest {
        val host = TermixHost(id = 12L, name = "desktop", ip = "192.0.2.20")
        viewModel.selectHost(host)
        advanceUntilIdle()

        assertEquals(host, viewModel.uiState.value.selectedHost)
        assertEquals("192.0.2.20", viewModel.uiState.value.config.hostIp)
    }

    @Test
    fun connectAndDisconnect_updatesConnectionState() = runTest {
        viewModel.connect()
        advanceUntilIdle()

        assertTrue(streamClient.isConnected)
        assertEquals(StreamConnectionStatus.Connected, viewModel.uiState.value.streamState.status)

        viewModel.disconnect()
        advanceUntilIdle()

        assertEquals(false, streamClient.isConnected)
        assertEquals(StreamConnectionStatus.Disconnected, viewModel.uiState.value.streamState.status)
    }

    @Test
    fun setTransportModeAndCodec_updatesConfigAndClient() = runTest {
        viewModel.setTransportMode(StreamTransportMode.TAILNET)
        viewModel.setCodec(StreamCodec.AV1)
        advanceUntilIdle()

        assertEquals(StreamTransportMode.TAILNET, viewModel.uiState.value.config.transportMode)
        assertEquals(StreamCodec.AV1, viewModel.uiState.value.config.codec)
        assertEquals(StreamCodec.AV1, streamClient.updatedConfig?.codec)
    }

    @Test
    fun clipboardBridge_pullAndPush_syncsState() = runTest {
        viewModel.pullClipboard()
        advanceUntilIdle()

        assertEquals("Remote desktop clipboard", viewModel.uiState.value.clipboardState.lastSyncedText)

        viewModel.pushClipboard("Pushed from UI")
        advanceUntilIdle()

        assertEquals("Pushed from UI", clipboardBridge.lastPushedText)
        assertEquals("Pushed from UI", viewModel.uiState.value.clipboardState.lastSyncedText)
    }

    @Test
    fun toggleAutoSyncClipboard_updatesState() = runTest {
        viewModel.toggleAutoSyncClipboard(true)
        advanceUntilIdle()

        assertTrue(clipboardBridge.autoSyncEnabled)
        assertTrue(viewModel.uiState.value.clipboardState.autoSyncEnabled)
    }

    @Test
    fun defaultTelemetry_isAllZeroNotConfiguredValues() {
        val telemetry = viewModel.uiState.value.telemetry
        assertEquals(0.0, telemetry.fps, 0.0)
        assertEquals(0, telemetry.bitrateKbps)
        assertEquals(0, telemetry.rttMs)
        assertEquals(0, telemetry.width)
        assertEquals(0, telemetry.height)
        assertEquals(false, telemetry.hasData)
    }

    @Test
    fun defaultResolution_isWuxga1200p16by10() {
        val config = viewModel.uiState.value.config
        assertEquals(StreamResolution.WUXGA_1200P, config.resolution)
        assertEquals(1920, config.width)
        assertEquals(1200, config.height)
    }

    @Test
    fun setResolution_superUltrawideUpdatesSizeAndRecommendedBitrate() = runTest {
        viewModel.setResolution(StreamResolution.SUPER_ULTRAWIDE_1200P)
        advanceUntilIdle()

        val config = viewModel.uiState.value.config
        assertEquals(StreamResolution.SUPER_ULTRAWIDE_1200P, config.resolution)
        assertEquals(3840, config.width)
        assertEquals(1200, config.height)
        assertEquals(40000, config.bitrateKbps)
        assertEquals(StreamResolution.SUPER_ULTRAWIDE_1200P, streamClient.updatedConfig?.resolution)
        assertEquals(40000, streamClient.updatedConfig?.bitrateKbps)
    }

    @Test
    fun spatialPanelDimensions_scaleAcrossAspectRatiosWithoutWingOverlap() {
        val presets = listOf(
            StreamResolution.WUXGA_1200P,
            StreamResolution.ULTRAWIDE_1200P,
            StreamResolution.UWQHD_1440P,
            StreamResolution.SUPER_ULTRAWIDE_1200P,
        )
        val wingWidthDp = 640
        val widths = presets.map { it.spatialPanelWidthDp() }
        val offsets = presets.map { it.spatialWingOffsetXDp(wingWidthDp = wingWidthDp) }

        for (i in 0 until presets.lastIndex) {
            assertTrue(widths[i] < widths[i + 1])
            assertTrue(offsets[i] < offsets[i + 1])
        }
        presets.forEachIndexed { index, _ ->
            assertTrue(offsets[index] > (widths[index] / 2) + (wingWidthDp / 2))
        }
    }

    private val desktop = HostApp(1, "Desktop")
    private val remoteMonitor = HostApp(7, "Remote Monitor")
    private val streamHost = TermixHost(id = 12L, name = "desktop", ip = "192.0.2.20")

    @Test
    fun selectHost_pairedHost_populatesAppsFromHost() = runTest {
        streamClient.discovery = { AppDiscovery.Loaded(HostAppCatalog(listOf(desktop, remoteMonitor), 0)) }
        viewModel.selectHost(streamHost)
        advanceUntilIdle()
        val picker = viewModel.uiState.value.appPicker
        assertEquals(AppListStatus.Loaded, picker.status)
        assertEquals(listOf(desktop, remoteMonitor), picker.apps)
        assertEquals(1, viewModel.uiState.value.config.appId)
    }

    @Test
    fun selectHost_unpairedHost_keepsDesktopDefaultWithoutApps() = runTest {
        viewModel.selectHost(streamHost)
        advanceUntilIdle()
        val state = viewModel.uiState.value
        assertEquals(AppListStatus.Unpaired, state.appPicker.status)
        assertTrue(state.appPicker.apps.isEmpty())
        assertEquals("Desktop", state.config.appTitle)
        assertNull(state.config.appId)
    }

    @Test
    fun refreshApps_offline_surfacesErrorAndKeepsLastSelection() = runTest {
        streamClient.discovery = { AppDiscovery.Loaded(HostAppCatalog(listOf(desktop, remoteMonitor), 0)) }
        viewModel.selectHost(streamHost)
        advanceUntilIdle()
        viewModel.selectApp(remoteMonitor)
        streamClient.discovery = { throw java.net.ConnectException("failed to connect to /192.0.2.20") }
        viewModel.refreshApps()
        advanceUntilIdle()
        val state = viewModel.uiState.value
        assertEquals(AppListStatus.Error, state.appPicker.status)
        assertEquals("The PC did not answer.", state.appPicker.message)
        assertEquals(listOf(desktop, remoteMonitor), state.appPicker.apps)
        assertEquals(7, state.config.appId)
        viewModel.connect()
        advanceUntilIdle()
        assertEquals(7, streamClient.lastConnectedConfig?.appId)
    }

    @Test
    fun connect_emptyAppList_refusesWithExplicitMessage() = runTest {
        streamClient.discovery = { AppDiscovery.Loaded(HostAppCatalog(emptyList(), 0)) }
        viewModel.selectHost(streamHost)
        advanceUntilIdle()
        viewModel.connect()
        advanceUntilIdle()
        assertEquals("Host has no apps to stream", viewModel.uiState.value.errorMessage)
        assertNull(streamClient.lastConnectedConfig)
    }

    @Test
    fun connect_firstConnect_refreshesAppListAfterPairing() = runTest {
        viewModel.selectHost(streamHost)
        advanceUntilIdle()
        streamClient.discovery = { AppDiscovery.Loaded(HostAppCatalog(listOf(desktop), 1)) }
        viewModel.connect()
        advanceUntilIdle()
        assertEquals(AppListStatus.Loaded, viewModel.uiState.value.appPicker.status)
        assertEquals(1, viewModel.uiState.value.appPicker.catalog?.currentGame)
    }

    @Test
    fun forgetPairing_doesNotFireUntilConfirmed() = runTest {
        viewModel.requestForgetPairing()
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.confirmingForgetPairing)
        assertEquals(0, streamClient.forgetPairingCalls)

        viewModel.confirmForgetPairing()
        advanceUntilIdle()
        assertEquals(1, streamClient.forgetPairingCalls)
        assertEquals(false, viewModel.uiState.value.confirmingForgetPairing)
    }

    @Test
    fun forgetPairing_confirmedAfterAStreamHasBegun_leavesTheStreamAlone() = runTest {
        viewModel.requestForgetPairing()
        viewModel.connect()
        advanceUntilIdle()
        viewModel.confirmForgetPairing()
        advanceUntilIdle()
        assertEquals(false, viewModel.uiState.value.confirmingForgetPairing)
        assertEquals(0, streamClient.forgetPairingCalls)
        assertEquals(StreamConnectionStatus.Connected, viewModel.uiState.value.streamState.status)
    }

    @Test
    fun forgetPairing_cancelNeverFires() = runTest {
        viewModel.requestForgetPairing()
        viewModel.cancelForgetPairing()
        advanceUntilIdle()
        assertEquals(false, viewModel.uiState.value.confirmingForgetPairing)
        assertEquals(0, streamClient.forgetPairingCalls)
    }

    @Test
    fun forgetPairing_confirmWithoutRequestIsIgnored() = runTest {
        viewModel.confirmForgetPairing()
        advanceUntilIdle()
        assertEquals(0, streamClient.forgetPairingCalls)
    }

    @Test
    fun keyboard_toggleFlipsAndDoesNotOutliveTheSession() = runTest {
        viewModel.connect()
        advanceUntilIdle()
        viewModel.toggleKeyboard()
        assertTrue(viewModel.uiState.value.keyboardRequested)
        viewModel.toggleKeyboard()
        assertEquals(false, viewModel.uiState.value.keyboardRequested)

        viewModel.toggleKeyboard()
        viewModel.disconnect()
        advanceUntilIdle()
        assertEquals(false, viewModel.uiState.value.keyboardRequested)
    }

    @Test
    fun hostName_prefersPickedHostThenConfiguredHost() = runTest {
        assertEquals(viewModel.uiState.value.config.hostIp.takeIf { it.isNotBlank() }, viewModel.uiState.value.hostName)
        viewModel.selectHost(streamHost)
        advanceUntilIdle()
        assertEquals("desktop", viewModel.uiState.value.hostName)
    }

    @Test
    fun closingTheRunningApp_isOnlyForThatOneStart() = runTest {
        viewModel.selectHost(streamHost)
        viewModel.selectApp(remoteMonitor)
        viewModel.closeRunningAppAndStart()
        advanceUntilIdle()
        assertEquals(true, streamClient.lastConnectedConfig?.replaceRunningApp)
        assertEquals("Remote Monitor", streamClient.lastConnectedConfig?.appTitle)

        viewModel.disconnect()
        viewModel.connect()
        advanceUntilIdle()
        assertEquals(false, streamClient.lastConnectedConfig?.replaceRunningApp)
    }

    @Test
    fun resumingTheRunningApp_opensThatAppAndClosesNothing() = runTest {
        streamClient.discovery = { AppDiscovery.Loaded(HostAppCatalog(listOf(desktop, remoteMonitor), 7)) }
        viewModel.selectHost(streamHost)
        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.config.appId)

        viewModel.resumeRunningApp()
        advanceUntilIdle()

        assertEquals(7, streamClient.lastConnectedConfig?.appId)
        assertEquals(false, streamClient.lastConnectedConfig?.replaceRunningApp)
    }

    private val otherHost = TermixHost(id = 13L, name = "nas", ip = "192.0.2.30")

    @Test
    fun anotherPc_startsWithoutTheAppAndTheErrorOfTheOneBefore() = runTest {
        viewModel.selectHost(streamHost)
        viewModel.selectApp(remoteMonitor)
        streamClient.fail(StreamFailure.NO_ANSWER, "timeout", hostIp = streamHost.ip)
        advanceUntilIdle()
        assertEquals("timeout", viewModel.uiState.value.errorMessage)

        viewModel.selectHost(otherHost)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertNull(state.errorMessage)
        assertEquals(StreamConnectionStatus.Disconnected, state.streamState.status)
        assertNull(state.config.appId)
        assertEquals("Desktop", state.config.appTitle)
    }

    @Test
    fun theSamePcPickedAgain_keepsItsApp() = runTest {
        viewModel.selectHost(streamHost)
        viewModel.selectApp(remoteMonitor)
        viewModel.selectHost(streamHost)
        advanceUntilIdle()
        assertEquals(7, viewModel.uiState.value.config.appId)
    }

    @Test
    fun theSamePcPickedAgain_keepsWhatTheScreenSaysAboutIt() = runTest {
        streamClient.discovery = { AppDiscovery.Loaded(HostAppCatalog(listOf(desktop, remoteMonitor), 0)) }
        viewModel.selectHost(streamHost)
        val page = "https://login.example.com/a"
        for (failure in listOf(StreamFailure.NO_ANSWER, StreamFailure.TAILSCALE_SIGN_IN)) {
            streamClient.fail(failure, "it went wrong", hostIp = streamHost.ip, loginUrl = page)
            advanceUntilIdle()
            val before = viewModel.uiState.value

            // Termix knows it under another name and with another status by now.
            val renamed = streamHost.copy(name = failure.name, status = HostStatus.ONLINE)
            viewModel.selectHost(renamed)
            val apps = viewModel.uiState.value.appPicker.apps
            assertEquals("the list stays while it is read again", before.appPicker.apps, apps)
            advanceUntilIdle()

            val after = viewModel.uiState.value
            assertEquals(before.streamState, after.streamState)
            assertEquals("it went wrong", after.errorMessage)
            assertEquals(renamed, after.selectedHost)
        }
        assertEquals(0, streamClient.disconnects)
    }

    @Test
    fun theConfiguredPcPickedForTheFirstTime_isTheOneOnTheScreenAlready() = runTest {
        val configured = streamHost.copy(ip = viewModel.uiState.value.config.hostIp)
        streamClient.fail(StreamFailure.NO_ANSWER, "timeout", hostIp = configured.ip)
        advanceUntilIdle()
        viewModel.selectHost(configured)
        advanceUntilIdle()
        assertEquals(StreamFailure.NO_ANSWER, viewModel.uiState.value.streamState.failure)
    }

    @Test
    fun aNewAddressOrAnotherEntry_isAnotherPc() = runTest {
        val moved = streamHost.copy(ip = "192.0.2.21")
        val sameAddress = otherHost.copy(ip = moved.ip)
        streamClient.refusalAwayFromHome = { ip -> "not $ip" }
        viewModel.selectHost(streamHost)
        for (host in listOf(moved, sameAddress)) {
            streamClient.fail(StreamFailure.NO_ANSWER, "timeout", hostIp = viewModel.uiState.value.config.hostIp)
            advanceUntilIdle()
            viewModel.selectHost(host)
            advanceUntilIdle()
            val state = viewModel.uiState.value
            assertNull(state.errorMessage)
            assertEquals(StreamConnectionStatus.Disconnected, state.streamState.status)
            assertEquals(host.ip, state.config.hostIp)
            assertEquals("not ${host.ip}", state.awayRefusal)
        }
    }

    @Test
    fun theSamePcPickedAgain_leavesItsRunningStreamAlone() = runTest {
        viewModel.selectHost(streamHost)
        viewModel.connect()
        advanceUntilIdle()
        viewModel.selectHost(streamHost)
        advanceUntilIdle()
        assertEquals(0, streamClient.disconnects)
        assertEquals(StreamConnectionStatus.Connected, viewModel.uiState.value.streamState.status)
    }

    @Test
    fun anotherPathWhileAnErrorShows_isForTheNextStart() = runTest {
        viewModel.selectHost(streamHost)
        streamClient.fail(StreamFailure.AWAY_FROM_HOME, "Only nas can stream.", hostIp = streamHost.ip)
        advanceUntilIdle()
        viewModel.setTransportMode(StreamTransportMode.DIRECT_UDP)
        advanceUntilIdle()
        assertEquals(StreamFailure.AWAY_FROM_HOME, viewModel.uiState.value.streamState.failure)
        viewModel.connect()
        advanceUntilIdle()
        assertEquals(StreamTransportMode.DIRECT_UDP, streamClient.lastConnectedConfig?.transportMode)
    }

    @Test
    fun aPcPickedWhileAnotherStreams_leavesTheStreamAlone() = runTest {
        viewModel.selectHost(streamHost)
        viewModel.connect()
        advanceUntilIdle()
        val disconnects = streamClient.disconnects

        viewModel.selectHost(otherHost)
        advanceUntilIdle()

        assertEquals(disconnects, streamClient.disconnects)
        assertEquals(StreamConnectionStatus.Connected, viewModel.uiState.value.streamState.status)
    }

    @Test
    fun aStreamThatBreaksOff_doesNotComeBackOnceAnotherPcIsPicked() = runTest {
        fun drop() {
            val session = streamClient.lastConnectedConfig
            streamClient._state.value = StreamConnectionState(StreamConnectionStatus.Reconnecting, session = session)
        }
        viewModel.selectHost(streamHost)
        viewModel.connect()
        advanceUntilIdle()

        drop()
        advanceUntilIdle()
        viewModel.selectHost(streamHost)
        advanceUntilIdle()
        assertEquals("the same PC is waited for", 0, streamClient.disconnects)
        viewModel.selectHost(otherHost)
        advanceUntilIdle()
        assertEquals("picked while it comes back", 1, streamClient.disconnects)

        drop()
        advanceUntilIdle()
        assertEquals("picked before it broke off", 2, streamClient.disconnects)
    }

    @Test
    fun aStreamOfAnotherWindow_isNotEndedHere() = runTest {
        viewModel.selectHost(otherHost)
        val session = StreamConfig(hostIp = streamHost.ip, start = StreamStarts.next())
        streamClient._state.value = StreamConnectionState(StreamConnectionStatus.Reconnecting, session = session)
        advanceUntilIdle()
        assertEquals(0, streamClient.disconnects)
    }

    @Test
    fun aDropThatIsSeenLate_doesNotEndTheNextStart() = runTest {
        viewModel.selectHost(streamHost)
        viewModel.connect()
        advanceUntilIdle()
        viewModel.selectHost(otherHost)
        streamClient._state.value =
            StreamConnectionState(StreamConnectionStatus.Reconnecting, session = streamClient.lastConnectedConfig)
        viewModel.connect()
        advanceUntilIdle()
        assertEquals(StreamConnectionStatus.Connected, streamClient.state.value.status)
        assertEquals(otherHost.ip, streamClient.state.value.targetHostIp)
    }

    @Test
    fun theAppListOfThePcBefore_isIgnoredWhenItComesLate() = runTest {
        val late = CompletableDeferred<AppDiscovery>()
        streamClient.discovery = { late.await() }
        viewModel.selectHost(streamHost)
        advanceUntilIdle()
        streamClient.discovery = { AppDiscovery.Unpaired }
        viewModel.selectHost(otherHost)
        late.complete(AppDiscovery.Loaded(HostAppCatalog(listOf(remoteMonitor), 7)))
        advanceUntilIdle()

        assertEquals(AppListStatus.Unpaired, viewModel.uiState.value.appPicker.status)
        assertNull(viewModel.uiState.value.config.appId)
    }

    @Test
    fun startWorksWhileTheAppListIsStillOnItsWay() = runTest {
        streamClient.discovery = { CompletableDeferred<AppDiscovery>().await() }
        viewModel.selectHost(streamHost)
        advanceUntilIdle()
        assertEquals(AppListStatus.Loading, viewModel.uiState.value.appPicker.status)

        viewModel.connect()
        advanceUntilIdle()

        assertEquals("Desktop", streamClient.lastConnectedConfig?.appTitle)
        assertEquals(streamHost.ip, streamClient.lastConnectedConfig?.hostIp)
    }

    @Test
    fun aRefusal_readsTheListAgainOnce() = runTest {
        viewModel.selectHost(streamHost)
        advanceUntilIdle()
        val before = streamClient.askedForApps
        streamClient.fail(StreamFailure.REFUSED, "Another app is running", hostIp = streamHost.ip)
        advanceUntilIdle()
        assertEquals(before + 1, streamClient.askedForApps)

        streamClient.fail(StreamFailure.NO_ANSWER, "timeout", hostIp = streamHost.ip)
        advanceUntilIdle()
        assertEquals(before + 1, streamClient.askedForApps)
    }

    @Test
    fun dismissingAnError_neverEndsAStream() = runTest {
        viewModel.connect()
        advanceUntilIdle()
        viewModel.dismissError()
        advanceUntilIdle()
        assertTrue(streamClient.isConnected)

        streamClient.fail(StreamFailure.LOST, "Connection lost")
        advanceUntilIdle()
        viewModel.dismissError()
        advanceUntilIdle()
        assertEquals(StreamConnectionStatus.Disconnected, viewModel.uiState.value.streamState.status)
        assertNull(viewModel.uiState.value.streamState.errorMessage)
    }

    @Test
    fun withoutAPc_nobodyIsAskedForApps() = runTest {
        if (StreamConfig.DEFAULT_HOST_IP.isNotBlank()) return@runTest
        viewModel.refreshApps()
        advanceUntilIdle()
        assertEquals(0, streamClient.askedForApps)
    }
}
