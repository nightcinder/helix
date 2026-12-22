package com.onyxlens.helix.ui.tree

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.terminal.TerminalBufferRegistry
import com.onyxlens.helix.ui.FakeAuthManager
import com.onyxlens.helix.ui.FakeClipboardBridge
import com.onyxlens.helix.ui.FakeHomelabRepository
import com.onyxlens.helix.ui.FakeMoonlightStreamClient
import com.onyxlens.helix.ui.FakeSpatialProbe
import com.onyxlens.helix.ui.FakeTerminalTransport
import com.onyxlens.helix.ui.FakeWorkspaceTreeRepository
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.SpatialViewModel
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.TreeViewModel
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
    private val metrics = contentTab(TabKind.METRICS, hostId = 20L, hostName = "desktop")
    private val streamClient = FakeMoonlightStreamClient()
    private val tree = TreeViewModel(FakeWorkspaceTreeRepository())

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

    /** Checks both the selected tab and what is drawn: the screen used to draw the stream over another tab. */
    private fun assertShown(message: String, kind: TabKind) {
        assertEquals(message, kind, tree.uiState.value.tabs.active?.kind)
        val metricsDrawn = composeRule.onAllNodesWithText("Memory").fetchSemanticsNodes().isNotEmpty()
        assertEquals("$message (drawn)", kind == TabKind.METRICS, metricsDrawn)
    }

    private fun setStream(status: StreamConnectionStatus) {
        streamClient._state.value = StreamConnectionState(
            status = status,
            activeTransport = StreamTransportMode.DIRECT_UDP,
            targetHostIp = desktop.ip,
        )
    }

    private fun showTree() {
        val detector = DisplayBackendDetector(FakeSpatialProbe())
        val dashboard = DashboardViewModel(
            authManager = FakeAuthManager().apply { _sessionState.value = AuthSessionState(isAuthenticated = true) },
            repository = FakeHomelabRepository().apply { _hosts.value = listOf(desktop) },
            displayBackendDetector = detector,
        )
        val terminal = TerminalViewModel(
            FakeTerminalTransport(),
            FakeWorkspaceTreeRepository(),
            TerminalBufferRegistry(scope),
        )
        val stream = StreamViewModel(streamClient, FakeClipboardBridge())
        val spatial = SpatialViewModel(detector)
        composeRule.setContent {
            HelixTheme {
                HelixTreeApp(
                    dashboardViewModel = dashboard,
                    terminalViewModel = terminal,
                    streamViewModel = stream,
                    spatialViewModel = spatial,
                    treeViewModel = tree,
                    onDetachWindow = {},
                    onRequestFullSpace = {},
                    onRequestHomeSpace = {},
                )
            }
        }
        composeRule.waitForIdle()
    }
}
