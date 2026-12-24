package com.onyxlens.helix.ui.panels

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.model.TermixSnippet
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.terminal.TerminalBufferRegistry
import com.onyxlens.helix.ui.FakeAuthManager
import com.onyxlens.helix.ui.FakeHomelabRepository
import com.onyxlens.helix.ui.FakeSpatialProbe
import com.onyxlens.helix.ui.FakeTerminalTransport
import com.onyxlens.helix.ui.FakeWorkspaceTreeRepository
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w800dp-h1200dp")
class SnippetTargetHostTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val core = TermixHost(id = 1L, name = "core", ip = "192.0.2.10")
    private val nas = TermixHost(id = 2L, name = "nas", ip = "192.0.2.30")
    private val homelab = FakeHomelabRepository().apply {
        _hosts.value = listOf(core, nas)
        _snippets.value = listOf(TermixSnippet(id = 7L, name = "Uptime", command = "uptime"))
    }

    @Before
    fun openSnippetsWithATerminalOnCore() {
        val dashboard = DashboardViewModel(
            authManager = FakeAuthManager(),
            repository = homelab,
            displayBackendDetector = DisplayBackendDetector(FakeSpatialProbe()),
        )
        val terminal = TerminalViewModel(
            FakeTerminalTransport(),
            FakeWorkspaceTreeRepository(),
            TerminalBufferRegistry(scope),
        )
        terminal.openHostSshTab(core)
        composeRule.setContent {
            HelixTheme {
                TerminalPanel(
                    terminalViewModel = terminal,
                    dashboardViewModel = dashboard,
                    nav = PanelNavState(leftTab = LeftTab.SNIPPETS),
                    onNavChange = {},
                )
            }
        }
        composeRule.waitForIdle()
    }

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun withoutAPick_runsOnTheActiveTabsHost() {
        composeRule.onNodeWithText("Run").performClick()
        composeRule.waitForIdle()
        assertEquals(7L to core.id, homelab.executeSnippetCalledWith)
    }

    @Test
    fun pickedTargetHost_winsOverTheActiveTabsHost() {
        composeRule.onNodeWithContentDescription("Target Host").performClick()
        composeRule.onNodeWithText("nas").performClick()
        composeRule.onNodeWithText("Run").performClick()
        composeRule.waitForIdle()
        assertEquals(7L to nas.id, homelab.executeSnippetCalledWith)
    }
}
