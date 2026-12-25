package com.onyxlens.helix.ui.tree

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.lifecycleScope
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.terminal.TerminalBufferRegistry
import com.onyxlens.helix.ui.FakeAuthManager
import com.onyxlens.helix.ui.FakeClipboardBridge
import com.onyxlens.helix.ui.FakeHomelabRepository
import com.onyxlens.helix.ui.FakeMoonlightStreamClient
import com.onyxlens.helix.ui.FakeSpatialProbe
import com.onyxlens.helix.ui.FakeTerminalTransport
import com.onyxlens.helix.ui.FakeWorkspaceTreeRepository
import com.onyxlens.helix.ui.house.LocalHouseEnabled
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.TreeViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The House row and the tabs, wired as every window with a tree does it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w800dp-h1200dp")
class TreeHouseWiringTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theRow_opensTheHouseTab_once() {
        val repo = FakeWorkspaceTreeRepository()
        val tree = TreeViewModel(repo)
        val dashboard = DashboardViewModel(
            authManager = FakeAuthManager(),
            repository = FakeHomelabRepository(),
            displayBackendDetector = DisplayBackendDetector(FakeSpatialProbe()),
        )
        val buffers = TerminalBufferRegistry(composeRule.activity.lifecycleScope)
        val terminal = TerminalViewModel(FakeTerminalTransport(), repo, buffers)
        val stream = StreamViewModel(FakeMoonlightStreamClient(), FakeClipboardBridge())
        var shown = 0
        composeRule.setContent {
            val treeState by tree.uiState.collectAsState()
            val dashboardState by dashboard.uiState.collectAsState()
            CompositionLocalProvider(LocalHouseEnabled provides true) {
                HelixTheme {
                    val wiring = rememberTreeWiring(
                        dashboardViewModel = dashboard,
                        dashboardUiState = dashboardState,
                        terminalViewModel = terminal,
                        streamViewModel = stream,
                        monitoringViewModel = null,
                        treeViewModel = tree,
                        treeUiState = treeState,
                        onEnsureTabsVisible = { shown++ },
                    )
                    Column {
                        wiring.treePane(Modifier.weight(1f)) {}
                        wiring.tabsPane(Modifier.weight(1f), null)
                    }
                }
            }
        }

        composeRule.onNodeWithText("House is not connected yet").assertDoesNotExist()
        repeat(2) {
            // The row comes before the tab that it opens.
            composeRule.onAllNodes(isSelectable() and hasText("House"))[0].performClick()
            composeRule.waitForIdle()
        }

        assertEquals(listOf(TabKind.HOUSE), tree.uiState.value.tabs.tabs.map { it.kind })
        assertEquals(TabKind.HOUSE, tree.uiState.value.tabs.active?.kind)
        assertEquals(2, shown)
        composeRule.onNodeWithText("House is not connected yet").assertExists()
        composeRule.onAllNodes(isSelectable() and isSelected() and hasText("House"))[0].assertExists()
    }
}
