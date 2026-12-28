package com.onyxlens.helix.ui.tree

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.core.model.StreamConfig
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
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.TreeViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Tree pop-out button in a stream tab, while the stream is reconnecting (Tree, Full Space wiring). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1200dp-h900dp")
class TreeReconnectPopOutTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val desktop = TermixHost(id = 20L, name = "desktop", ip = "192.0.2.20")
    private val streamClient = FakeMoonlightStreamClient()
    private val tree = TreeViewModel(FakeWorkspaceTreeRepository())

    @After
    fun tearDown() = scope.cancel()

    private fun show(status: StreamConnectionStatus) {
        tree.openTab(desktop.streamTab())
        streamClient._state.value = StreamConnectionState(
            status = status,
            activeTransport = StreamTransportMode.DIRECT_UDP,
            targetHostIp = desktop.ip,
            session = StreamConfig(hostIp = desktop.ip, hostName = desktop.name, start = 7),
        )
        val homelab = FakeHomelabRepository().apply { _hosts.value = listOf(desktop) }
        val dashboard = DashboardViewModel(
            authManager = FakeAuthManager().apply { _sessionState.value = AuthSessionState(isAuthenticated = true) },
            repository = homelab,
            displayBackendDetector = DisplayBackendDetector(FakeSpatialProbe()),
        )
        val terminal = TerminalViewModel(
            FakeTerminalTransport(),
            FakeWorkspaceTreeRepository(),
            TerminalBufferRegistry(scope),
        )
        val stream = StreamViewModel(streamClient, FakeClipboardBridge())
        composeRule.setContent {
            HelixTheme {
                CompositionLocalProvider() {
                    val dashState by dashboard.uiState.collectAsStateWithLifecycle()
                    val treeState by tree.uiState.collectAsStateWithLifecycle()
                    val wiring = rememberTreeWiring(
                        dashboardViewModel = dashboard,
                        dashboardUiState = dashState,
                        terminalViewModel = terminal,
                        streamViewModel = stream,
                        treeViewModel = tree,
                        treeUiState = treeState,
                        monitoringViewModel = null,
                        onToggleStreamPopOut = {},
                    )
                    wiring.tabsPane(Modifier.fillMaxSize(), null)
                }
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun duringAReconnect_theTreePopOutButtonIsHidden() {
        show(StreamConnectionStatus.Reconnecting)
        composeRule.onNodeWithContentDescription("Pop out stream").assertDoesNotExist()
    }

    @Test
    fun withoutAStream_theTreePopOutButtonIsShown() {
        show(StreamConnectionStatus.Disconnected)
        composeRule.onNodeWithContentDescription("Pop out stream").assertExists()
    }
}
