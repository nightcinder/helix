package com.onyxlens.helix.ui.panels

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val core = TermixHost(id = 1L, name = "core", ip = "192.0.2.10")
    private val nas = TermixHost(id = 2L, name = "nas", ip = "192.0.2.30")
    private val homelab = FakeHomelabRepository().apply {
        _hosts.value = listOf(core, nas)
        _snippets.value = listOf(TermixSnippet(id = 7L, name = "Uptime", command = "uptime"))
    }

    private val dashboard by lazy {
        DashboardViewModel(
            authManager = FakeAuthManager(),
            repository = homelab,
            displayBackendDetector = DisplayBackendDetector(FakeSpatialProbe()),
        )
    }
    private var nav by mutableStateOf(PanelNavState(leftTab = LeftTab.SNIPPETS))
    private var panelShown by mutableStateOf(true)

    @Before
    fun openSnippetsWithATerminalOnCore() {
        val terminal = TerminalViewModel(
            FakeTerminalTransport(),
            FakeWorkspaceTreeRepository(),
            TerminalBufferRegistry(scope),
        )
        terminal.openHostSshTab(core)
        composeRule.setContent {
            HelixTheme {
                if (panelShown) {
                    TerminalPanel(
                        terminalViewModel = terminal,
                        dashboardViewModel = dashboard,
                        nav = nav,
                        onNavChange = { nav = it },
                    )
                }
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
        composeRule.onNodeWithText("nas").performClick()
        composeRule.onNodeWithText("Run").performClick()
        composeRule.waitForIdle()
        assertEquals(7L to nas.id, homelab.executeSnippetCalledWith)
    }

    @Test
    fun aPick_isOnlyForTheSnippets_andAsksForNoMetrics() {
        val selected = dashboard.uiState.value.selectedHostId
        homelab._liveMetricsByHost.value = emptyMap()
        composeRule.onNodeWithText("nas").performClick()
        composeRule.waitForIdle()
        assertEquals(selected, dashboard.uiState.value.selectedHostId)
        assertTrue("nobody asked nas for metrics", homelab._liveMetricsByHost.value.isEmpty())
    }

    @Test
    fun leftWhileThePanelWasHidden_thePageBeginsAnew() {
        composeRule.onNodeWithText("nas").performClick()
        composeRule.runOnIdle { panelShown = false }
        composeRule.runOnIdle { nav = nav.showTerminal() }
        composeRule.runOnIdle { panelShown = true }
        composeRule.onNodeWithText("Snippets").performClick()
        composeRule.onNodeWithText("Run").performClick()
        composeRule.waitForIdle()
        assertEquals(7L to core.id, homelab.executeSnippetCalledWith)
    }

    @Test
    fun theOutputNamesItsHost() {
        composeRule.onNodeWithText("nas").performClick()
        composeRule.onNodeWithText("Run").performClick()
        composeRule.onNodeWithText("Uptime finished on nas").assertExists()
    }

    @Test
    fun aFailure_isShownOnThePage_andOnTheTerminal_untilItIsDismissed() {
        composeRule.onNodeWithText("Run").performClick()
        composeRule.onNodeWithText("Uptime finished on core").assertExists()
        homelab.executeSnippetFailure = IllegalStateException("connection lost")
        composeRule.onNodeWithText("Run").performClick()
        composeRule.onNodeWithText("Uptime finished on core").assertDoesNotExist()
        composeRule.onNodeWithText("Snippet execution failed: connection lost").assertExists()
        assertNull("no second message in the banner", dashboard.uiState.value.errorMessage)

        composeRule.runOnIdle { nav = nav.selectLeftTab(LeftTab.TERMINAL) }
        composeRule.onNodeWithText("Snippet execution failed: connection lost").assertExists()
        composeRule.onNodeWithContentDescription("Dismiss snippet error").performClick()
        composeRule.onNodeWithText("Snippet execution failed: connection lost").assertDoesNotExist()
    }

    @Test
    fun back_leadsToTheTerminal() {
        composeRule.runOnIdle { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
        assertEquals(LeftTab.TERMINAL, nav.leftTab)
        assertFalse("the app stays", composeRule.activity.isFinishing)
    }
}
