package com.onyxlens.helix.ui.stream

import com.onyxlens.helix.core.model.HostApp
import com.onyxlens.helix.core.model.HostAppCatalog
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.StreamCodec
import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamFailure
import com.onyxlens.helix.core.model.StreamResolution
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.stream.WakeFailure
import com.onyxlens.helix.ui.FakeClipboardBridge
import com.onyxlens.helix.ui.FakeMoonlightStreamClient
import com.onyxlens.helix.ui.cockpit.dockStreamChip
import com.onyxlens.helix.ui.state.AppListStatus
import com.onyxlens.helix.ui.state.AppPickerState
import com.onyxlens.helix.ui.state.StreamUiState
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.StreamViewportState
import com.onyxlens.helix.ui.state.WakeState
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Checks LaunchView across wake/session overlaps, PC/app names after recreation, and second-window reconnects. */
@OptIn(ExperimentalCoroutinesApi::class)
class StreamStateOverlapTest {

    private val desk = TermixHost(id = 3, name = "desk", ip = "192.0.2.20")
    private val nas = TermixHost(id = 2, name = "nas", ip = "192.0.2.30")
    private val client = FakeMoonlightStreamClient()

    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun hosts() = LaunchHosts(
        hosts = listOf(LaunchHost(desk, HostStatus.SLEEPING, canWake = true), LaunchHost(nas, HostStatus.ONLINE)),
        pickHere = true,
        loading = false,
        failed = false,
        onRefresh = {},
        onWake = {},
        onShowStream = {},
    )

    private fun sessionState(
        host: TermixHost,
        status: StreamConnectionStatus,
        appTitle: String = "Game",
        start: Long = 7,
        failure: StreamFailure? = null,
    ) = StreamConnectionState(
        status = status,
        activeTransport = StreamTransportMode.DIRECT_UDP,
        targetHostIp = host.ip,
        pairingPin = if (status == StreamConnectionStatus.Pairing) "4821" else null,
        stage = if (status == StreamConnectionStatus.Connecting) "Checking pairing" else null,
        reconnectTry = if (status == StreamConnectionStatus.Reconnecting) 2 else 0,
        errorMessage = when {
            status == StreamConnectionStatus.Error -> "failed"
            status == StreamConnectionStatus.Disconnected && failure == null -> "The host ended the stream"
            else -> null
        },
        failure = failure,
        session = StreamConfig(
            hostIp = host.ip,
            hostName = host.name,
            appId = 2,
            appTitle = appTitle,
            codec = StreamCodec.AV1,
            resolution = StreamResolution.QHD_1440P,
            start = start,
        ),
    )

    private fun StreamUiState.chipField(label: String) =
        dockStreamChip(this).fields.firstOrNull { it.label == label }?.value

    @Test
    fun activityRecreatedDuringErrorOrHostEnd_keepsPcAndAppName() = runTest {
        val errorState = sessionState(
            desk,
            StreamConnectionStatus.Error,
            appTitle = "Game",
            failure = StreamFailure.REFUSED,
        )
        client._state.value = errorState
        val afterError = StreamViewModel(client, FakeClipboardBridge())
        advanceUntilIdle()
        assertEquals("desk", afterError.uiState.value.hostName)
        assertEquals("Game", afterError.uiState.value.config.appTitle)
        val copy = failureCopy(afterError.uiState.value.streamState, "desk", "Game", null)
        assertEquals("desk did not start Game", copy.title)

        client._state.value = sessionState(desk, StreamConnectionStatus.Disconnected, appTitle = "Game")
        val afterHostEnd = StreamViewModel(client, FakeClipboardBridge())
        advanceUntilIdle()
        assertEquals("desk", afterHostEnd.uiState.value.hostName)
        assertEquals("Game", afterHostEnd.uiState.value.config.appTitle)
        assertEquals("The host ended the stream", afterHostEnd.uiState.value.errorMessage)
    }

    @Test
    fun activityRecreatedAfterHostOpenedAnotherApp_showsRealAppAndUpdatesNameOnRefresh() = runTest {
        client._state.value = sessionState(desk, StreamConnectionStatus.Connected, appTitle = "Game")
        val recreated = StreamViewModel(client, FakeClipboardBridge())
        advanceUntilIdle()
        assertEquals("desk", recreated.uiState.value.pcInUse())
        assertEquals("Game", recreated.uiState.value.chipField("App"))

        val renamed = desk.copy(name = "desk-renamed")
        recreated.selectHost(renamed)
        advanceUntilIdle()
        assertEquals("desk-renamed", recreated.uiState.value.hostName)
        assertEquals("desk-renamed", recreated.uiState.value.pcInUse())
        assertEquals("Game", recreated.uiState.value.config.appTitle)
    }

    @Test
    fun windowOpenedAfterStreamStarted_picksOtherPc_stopsReconnectWhenItDrops() = runTest {
        client._state.value = sessionState(desk, StreamConnectionStatus.Connected, start = 42)
        val second = StreamViewModel(client, FakeClipboardBridge())
        advanceUntilIdle()
        second.selectHost(nas)
        advanceUntilIdle()
        assertEquals("Connected stream stays alive", 0, client.disconnects)
        assertEquals("desk", second.uiState.value.pcInUse())
        assertEquals("Game", second.uiState.value.chipField("App"))

        client._state.value = sessionState(desk, StreamConnectionStatus.Reconnecting, start = 42)
        advanceUntilIdle()
        assertEquals("second window adopted found session so it stops its reconnect", 1, client.disconnects)
    }

    @Test
    fun windowOpenedBeforeStreamStarted_picksOtherPc_leavesReconnectAlone() = runTest {
        val second = StreamViewModel(client, FakeClipboardBridge())
        second.selectHost(nas)
        advanceUntilIdle()

        client._state.value = sessionState(desk, StreamConnectionStatus.Reconnecting, start = 77)
        advanceUntilIdle()
        assertEquals(0, client.disconnects)
        assertEquals("desk", second.uiState.value.pcInUse())
        assertEquals("Game", second.uiState.value.chipField("App"))
    }

    @Test
    fun wakeWaiting_withActiveStatuses_showsWakingExceptPairing() {
        val wait = WakeState.Waiting(desk, progress = 0.25f)
        for (status in StreamConnectionStatus.entries) {
            val ui = StreamViewportState(
                streamState = sessionState(desk, status),
                config = StreamConfig(hostIp = desk.ip, appId = 1, appTitle = "Desktop"),
                selectedHost = desk,
                wake = wait,
            )
            val view = launchView(ui, hosts(), askedAboutApp = false, away = false)
            if (status == StreamConnectionStatus.Pairing) {
                assertTrue(status.name, view is LaunchView.Pairing)
            } else {
                assertTrue(status.name, view is LaunchView.Waking)
            }
        }
    }

    @Test
    fun pcRenamedOrMissingFromTermix_sessionHostNamePrefersLiveThenSavedThenIp() {
        val unnamed = StreamConnectionState(
            status = StreamConnectionStatus.Connecting,
            targetHostIp = "192.0.2.99",
            session = StreamConfig(hostIp = "192.0.2.99", hostName = null),
        )
        val ui = StreamViewportState(
            streamState = unnamed,
            config = StreamConfig(hostIp = desk.ip),
            selectedHost = desk,
        )
        assertEquals("192.0.2.99", sessionHostName(ui, hosts()))

        val named = unnamed.copy(session = StreamConfig(hostIp = "192.0.2.99", hostName = "attic"))
        assertEquals("attic", sessionHostName(ui.copy(streamState = named), hosts()))

        val inTermix = sessionState(nas, StreamConnectionStatus.Connecting)
        assertEquals("nas", sessionHostName(ui.copy(streamState = inTermix), hosts()))
    }

    @Test
    fun appPickerRunningOtherApp_notAffectedByWakeNull() {
        val ui = StreamViewportState(
            streamState = StreamConnectionState(),
            config = StreamConfig(hostIp = desk.ip, appId = 1, appTitle = "Desktop"),
            selectedHost = desk,
            appPicker = AppPickerState(
                AppListStatus.Loaded,
                HostAppCatalog(listOf(HostApp(1, "Desktop"), HostApp(2, "Game")), currentGame = 2),
            ),
        )
        val view = launchView(ui, hosts(), askedAboutApp = true, away = false)
        assertEquals(LaunchView.AppRunning("Game"), view)
    }

    @Test
    fun connectThenSwitchHostDuringConnecting_keepsSessionNameAndConfig() = runTest {
        val vm = StreamViewModel(client, FakeClipboardBridge())
        vm.selectHost(desk)
        client.keepsConnecting = true
        vm.connect()
        runCurrent()
        vm.selectHost(nas)
        runCurrent()
        assertEquals("desk", vm.uiState.value.pcInUse())
        assertEquals(0, client.disconnects)
        assertEquals(nas.ip, vm.uiState.value.config.hostIp)
    }

    @Test
    fun nullHostName_blankDisplayName_fallsBackToIp() {
        val ui = StreamUiState(
            selectedHost = desk.copy(name = ""),
            config = StreamConfig(hostIp = desk.ip, hostName = null),
        )
        assertEquals(desk.ip, ui.hostName)
        assertEquals(desk.ip, ui.pcInUse())
    }

    @Test
    fun hostSwitchedDuringError_clearsOldErrorAndDisconnectsClient() = runTest {
        val vm = StreamViewModel(client, FakeClipboardBridge())
        vm.selectHost(desk)
        client.fail(
            StreamFailure.NO_ANSWER,
            "timeout",
            hostIp = desk.ip,
            session = StreamConfig(hostIp = desk.ip, hostName = desk.name, start = 5),
        )
        runCurrent()
        vm.selectHost(nas)
        advanceUntilIdle()
        assertEquals(1, client.disconnects)
        assertNull(vm.uiState.value.errorMessage)
        assertEquals(StreamConnectionStatus.Disconnected, vm.uiState.value.streamState.status)
    }

    @Test
    fun staleWakeFailure_doesNotHideAnotherWindowsConnectingOrReconnecting() {
        val failedWake = WakeState.Failed(desk, WakeFailure.DID_NOT_WAKE)
        for (status in listOf(StreamConnectionStatus.Connecting, StreamConnectionStatus.Reconnecting)) {
            val ui = StreamViewportState(
                streamState = sessionState(nas, status),
                config = StreamConfig(hostIp = desk.ip, appId = 1, appTitle = "Desktop"),
                selectedHost = desk,
                wake = failedWake,
            )
            val view = launchView(ui, hosts(), askedAboutApp = false, away = false)
            assertTrue("expected $status view, got $view", view !is LaunchView.NotAwake)
        }
    }

    private fun viewOf(session: StreamConnectionState, hosts: LaunchHosts = hosts(), picked: TermixHost? = desk) =
        launchView(
            StreamViewportState(
                streamState = session,
                config = StreamConfig(hostIp = desk.ip),
                selectedHost = picked,
            ),
            hosts,
            askedAboutApp = false,
            away = false,
        )

    @Test
    fun anotherPcUnderWay_isNamed_inThePlaceOfThePickedOne() {
        val underWay = StreamConnectionStatus.entries.filter { it.isUnderWay }
        assertEquals(4, underWay.size)
        for (status in underWay) {
            val connecting = status != StreamConnectionStatus.Connected
            assertEquals(LaunchView.OtherStreams("nas", connecting, nas), viewOf(sessionState(nas, status)))
        }
        for (status in StreamConnectionStatus.entries - underWay.toSet()) {
            assertTrue("$status is over", viewOf(sessionState(nas, status)) !is LaunchView.OtherStreams)
        }
    }

    @Test
    fun ownPc_orNobodyPickedOne_showsTheStreamItself() {
        val connecting = StreamConnectionStatus.Connecting
        assertTrue(viewOf(sessionState(desk, connecting)) is LaunchView.Connecting)
        assertTrue(viewOf(sessionState(nas, connecting), picked = null) is LaunchView.Connecting)
    }

    @Test
    fun anotherPcThatLeftTermix_canStillBeEnded() {
        val view = viewOf(sessionState(nas, StreamConnectionStatus.Connected), hosts().copy(hosts = emptyList()))
        assertEquals(LaunchView.OtherStreams("nas", connecting = false, host = null), view)
    }
}
