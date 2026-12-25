package com.onyxlens.helix.ui.tree

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.model.TermixSnippet
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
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
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1200dp-h900dp")
class TreeSnippetsTabTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val detector = DisplayBackendDetector(FakeSpatialProbe())
    private val tree = TreeViewModel(FakeWorkspaceTreeRepository())
    private val homelab = FakeHomelabRepository().apply {
        _hosts.value = listOf(TermixHost(id = 1L, name = "core"), TermixHost(id = 2L, name = "nas"))
        _snippets.value = listOf(TermixSnippet(id = 7L, name = "Uptime", command = "uptime"))
    }
    private val dashboard = DashboardViewModel(
        authManager = FakeAuthManager().apply { _sessionState.value = AuthSessionState(isAuthenticated = true) },
        repository = homelab,
        displayBackendDetector = detector,
    )

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun aPickedHost_runsTheSnippet_andTheOutputStandsThereOnce() {
        tree.openTab(contentTab(TabKind.SNIPPETS))
        showTree()
        val selected = dashboard.uiState.value.selectedHostId
        composeRule.onNode(hasText("nas") and isSelectable()).performClick()
        composeRule.onNodeWithText("Run").performClick()
        composeRule.waitForIdle()

        assertEquals(7L to 2L, homelab.executeSnippetCalledWith)
        assertEquals("the pick is only for the snippets", selected, dashboard.uiState.value.selectedHostId)
        composeRule.onAllNodesWithText("uptime: 14 days").assertCountEquals(1)
        composeRule.onNodeWithText("Uptime finished on nas").assertExists()

        tree.openTab(contentTab(TabKind.METRICS, hostId = 1L, hostName = "core"))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Uptime finished on nas").assertExists()
        composeRule.onNodeWithText("✕").performClick()
        tree.openTab(contentTab(TabKind.SNIPPETS))
        composeRule.waitForIdle()
        tree.openTab(contentTab(TabKind.METRICS, hostId = 1L, hostName = "core"))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Uptime finished on nas").assertDoesNotExist()
    }

    @Test
    fun aHostThatIsGone_isNotReplaced_andRunAsks() {
        tree.openTab(contentTab(TabKind.SNIPPETS))
        showTree()
        composeRule.onNode(hasText("nas") and isSelectable()).performClick()
        homelab._hosts.value = homelab._hosts.value.filter { it.name == "core" }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Run").performClick()
        composeRule.onNodeWithText("Choose a host for Uptime").assertExists()
        assertNull(homelab.executeSnippetCalledWith)
    }

    private fun showTree() {
        val terminal = TerminalViewModel(
            FakeTerminalTransport(),
            FakeWorkspaceTreeRepository(),
            TerminalBufferRegistry(scope),
        )
        val layout = CockpitLayoutManager(TreeStore, scope)
        val workspace = WorkspaceViewModel(FakeWorkspaceTreeRepository())
        val stream = StreamViewModel(FakeMoonlightStreamClient(), FakeClipboardBridge())
        val spatial = SpatialViewModel(detector)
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

    private object TreeStore : CockpitLayoutStore {
        override suspend fun read(): CockpitLayoutMode = CockpitLayoutMode.TREE
        override suspend fun write(mode: CockpitLayoutMode) = Unit
    }
}
