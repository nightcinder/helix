package com.onyxlens.helix.ui.tree

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamFailure
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.core.spatial.ExternalDisplayDescriptor
import com.onyxlens.helix.terminal.TerminalBufferRegistry
import com.onyxlens.helix.ui.FakeAuthManager
import com.onyxlens.helix.ui.FakeClipboardBridge
import com.onyxlens.helix.ui.FakeHomelabRepository
import com.onyxlens.helix.ui.FakeMoonlightStreamClient
import com.onyxlens.helix.ui.FakeSpatialProbe
import com.onyxlens.helix.ui.FakeTerminalTransport
import com.onyxlens.helix.ui.FakeWorkspaceTreeRepository
import com.onyxlens.helix.ui.dashboard.DashboardScreen
import com.onyxlens.helix.ui.layout.CockpitLayoutManager
import com.onyxlens.helix.ui.layout.CockpitLayoutMode
import com.onyxlens.helix.ui.layout.CockpitLayoutStore
import com.onyxlens.helix.ui.layout.LocalCockpitLayoutManager
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.SpatialViewModel
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.TreeViewModel
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1200dp-h900dp")
class TreeStreamFocusTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val desktop = TermixHost(id = 20L, name = "desktop", ip = "192.0.2.20")
    private val core = TermixHost(id = 10L, name = "core", ip = "192.0.2.10")
    private val metrics = contentTab(TabKind.METRICS, hostId = 20L, hostName = "desktop")
    private val streamClient = FakeMoonlightStreamClient()
    private val tree = TreeViewModel(FakeWorkspaceTreeRepository())
    private val homelab = FakeHomelabRepository().apply { _hosts.value = listOf(desktop, core) }
    private val probe = FakeSpatialProbe()
    private val detector = DisplayBackendDetector(probe)
    private val spatial = SpatialViewModel(detector)
    private val layout = CockpitLayoutManager(TreeLayoutStore, scope)

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun switchingToTreeDuringAStream_focusesItOnce_thenOtherTabsStayOpen() {
        tree.openTab(metrics)
        setStream(StreamConnectionStatus.Connecting)
        showTree()
        assertShown("the switch lands on the stream", TabKind.STREAM)

        tree.openTab(metrics)
        composeRule.waitForIdle()
        assertShown("a tab opened later stays open", TabKind.METRICS)

        setStream(StreamConnectionStatus.Connected)
        composeRule.waitForIdle()
        assertShown("a stream state change does not pull back", TabKind.METRICS)
    }

    @Test
    fun streamStartingWhileTreeIsOpen_leavesTheSelectedTabAlone() {
        tree.openTab(metrics)
        showTree()

        setStream(StreamConnectionStatus.Connecting)
        composeRule.waitForIdle()
        assertShown("a new stream does not take over", TabKind.METRICS)
    }

    @Test
    fun trackpadRoundTripDuringAStream_keepsTheTab_untilTheLayoutLeavesTree() {
        setStream(StreamConnectionStatus.Connecting)
        showTree()
        assertShown("the first look at Tree lands on the stream", TabKind.STREAM)
        tree.openTab(metrics)
        composeRule.waitForIdle()

        probe.externalDisplays = listOf(ExternalDisplayDescriptor(2, "URXR ONE"))
        spatial.detectDisplayBackend()
        composeRule.onNodeWithText("Exit").performClick()
        composeRule.waitForIdle()
        assertShown("back from the trackpad", TabKind.METRICS)

        spatial.setTrackpadDismissed(null)
        composeRule.onNodeWithText("Exit").assertExists()
        probe.externalDisplays = emptyList()
        spatial.detectDisplayBackend()
        composeRule.waitForIdle()
        assertShown("glasses unplugged", TabKind.METRICS)

        layout.setMode(CockpitLayoutMode.PANELS)
        composeRule.waitForIdle()
        layout.setMode(CockpitLayoutMode.TREE)
        composeRule.waitForIdle()
        assertShown("a new switch to Tree lands on the stream again", TabKind.STREAM)
    }

    @Test
    fun theTabOfAnotherPc_saysWhoStreams_leadsThere_andClosesWithoutEndingIt() {
        streamClient._state.value = StreamConnectionState(
            status = StreamConnectionStatus.Connected,
            activeTransport = StreamTransportMode.DIRECT_UDP,
            targetHostIp = core.ip,
            session = StreamConfig(hostIp = core.ip, hostName = core.name, start = 7),
        )
        tree.openTab(desktop.streamTab())
        showTree()
        assertEquals("the stream that runs goes first", core.id, tree.uiState.value.tabs.active?.hostId)

        val old = tree.uiState.value.tabs.tabs.first { it.hostId == desktop.id }
        composeRule.onNodeWithContentDescription("Select ${old.title}").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithText("core is streaming").assertExists()

        composeRule.onNodeWithText("Go to core").performClick()
        composeRule.waitForIdle()
        assertEquals(core.id, tree.uiState.value.tabs.active?.hostId)
        composeRule.onNodeWithText("core is streaming").assertDoesNotExist()

        composeRule.onNodeWithContentDescription("Close ${old.title}").performClick()
        composeRule.waitForIdle()
        assertEquals("the stream of core goes on", 0, streamClient.disconnects)
    }

    @Test
    fun theTabOfAPcThatLeftTheList_closesWithoutEndingTheStreamOfAnother() {
        streamClient._state.value = StreamConnectionState(
            status = StreamConnectionStatus.Connected,
            activeTransport = StreamTransportMode.DIRECT_UDP,
            targetHostIp = core.ip,
            session = StreamConfig(hostIp = core.ip, hostName = core.name, start = 7),
        )
        tree.openTab(contentTab(TabKind.STREAM, 99, "gone"))
        showTree()
        composeRule.onNodeWithContentDescription("Close Stream · gone").performClick()
        composeRule.waitForIdle()
        assertEquals("the stream of core goes on", 0, streamClient.disconnects)
    }

    @Test
    fun aPcThatTermixListsLater_isStillThePcOfItsTab() {
        homelab._hosts.value = listOf(desktop)
        setStream(StreamConnectionStatus.Connected, core)
        showTree()
        homelab._hosts.value = listOf(desktop, core)
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Close Stream · ${core.ip}").performClick()
        composeRule.waitForIdle()
        assertEquals("its stream ends with it", 1, streamClient.disconnects)
    }

    @Test
    fun theTabOfAPcThatTermixDoesNotList_showsItsStreamAgain_afterAnotherTab() {
        homelab._hosts.value = listOf(desktop)
        tree.openTab(desktop.streamTab())
        streamClient._state.value = StreamConnectionState(
            status = StreamConnectionStatus.Connected,
            activeTransport = StreamTransportMode.DIRECT_UDP,
            targetHostIp = core.ip,
            session = StreamConfig(hostIp = core.ip, hostName = core.name, start = 7),
        )
        showTree()
        assertEquals("the stream that runs goes first", "Stream · core", tree.uiState.value.tabs.active?.title)

        composeRule.onNodeWithContentDescription("Select Stream · ${desktop.name}")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithText("core is streaming").assertExists()
        composeRule.onNodeWithContentDescription("Select Stream · ${core.name}")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("core is streaming").assertDoesNotExist()
        assertEquals(0, streamClient.disconnects)
    }

    @Test
    fun closingATabAfterItsPcGotANewAddress_endsTheStream() {
        homelab._hosts.value = listOf(desktop)
        tree.openTab(desktop.streamTab())
        val newIp = "192.0.2.21"
        homelab._hosts.value = listOf(desktop.copy(ip = newIp))
        streamClient._state.value = StreamConnectionState(
            status = StreamConnectionStatus.Connected,
            activeTransport = StreamTransportMode.DIRECT_UDP,
            targetHostIp = newIp,
            session = StreamConfig(hostIp = newIp, hostName = desktop.name, start = 7),
        )
        showTree()
        composeRule.onNodeWithContentDescription("Close Stream · desktop").performClick()
        composeRule.waitForIdle()
        assertEquals("the same PC at its new address", 1, streamClient.disconnects)
    }

    @Test
    fun aPcThatTermixListsLater_isTheSamePcInItsTab() {
        homelab._hosts.value = listOf(desktop)
        val tab = core.copy(id = TermixHost.NOT_IN_TERMIX).streamTab()
        tree.openTab(tab)
        showTree()
        streamClient._state.value = StreamConnectionState(
            status = StreamConnectionStatus.Error,
            failure = StreamFailure.NO_ANSWER,
            targetHostIp = core.ip,
            session = StreamConfig(hostIp = core.ip, hostName = core.name, start = 7),
        )
        homelab._hosts.value = listOf(desktop, core.copy(macAddress = "02:00:00:00:00:01"))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Wake", substring = true).assertExists()
        composeRule.onNodeWithContentDescription("Select ${tab.title}").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals("what went wrong stays on screen", 0, streamClient.disconnects)

        tree.openTab(core.streamTab())
        val open = tree.uiState.value.tabs.tabs.filter { it.kind == TabKind.STREAM }
        assertEquals("one tab, which knows its host now", listOf<Long?>(core.id), open.map { it.hostId })
    }

    /** Checks both the selected tab and what is drawn: the screen used to draw the stream over another tab. */
    private fun assertShown(message: String, kind: TabKind) {
        assertEquals(message, kind, tree.uiState.value.tabs.active?.kind)
        val metricsDrawn = composeRule.onAllNodesWithText("Memory").fetchSemanticsNodes().isNotEmpty()
        assertEquals("$message (drawn)", kind == TabKind.METRICS, metricsDrawn)
    }

    private fun setStream(status: StreamConnectionStatus, pc: TermixHost = desktop) {
        streamClient._state.value = StreamConnectionState(
            status = status,
            activeTransport = StreamTransportMode.DIRECT_UDP,
            targetHostIp = pc.ip,
            session = StreamConfig(hostIp = pc.ip, start = 7).takeIf { pc != desktop },
        )
    }

    private fun showTree() {
        val dashboard = DashboardViewModel(
            authManager = FakeAuthManager().apply { _sessionState.value = AuthSessionState(isAuthenticated = true) },
            repository = homelab,
            displayBackendDetector = detector,
        )
        val terminal = TerminalViewModel(
            FakeTerminalTransport(),
            FakeWorkspaceTreeRepository(),
            TerminalBufferRegistry(scope),
        )
        val stream = StreamViewModel(streamClient, FakeClipboardBridge())
        val workspace = WorkspaceViewModel(FakeWorkspaceTreeRepository())
        composeRule.setContent {
            HelixTheme {
                CompositionLocalProvider(LocalCockpitLayoutManager provides layout) {
                    DashboardScreen(
                        viewModel = dashboard,
                        terminalViewModel = terminal,
                        workspaceViewModel = workspace,
                        streamViewModel = stream,
                        spatialViewModel = spatial,
                        treeViewModel = tree,
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    private object TreeLayoutStore : CockpitLayoutStore {
        override suspend fun read(): CockpitLayoutMode = CockpitLayoutMode.TREE
        override suspend fun write(mode: CockpitLayoutMode) = Unit
    }
}
