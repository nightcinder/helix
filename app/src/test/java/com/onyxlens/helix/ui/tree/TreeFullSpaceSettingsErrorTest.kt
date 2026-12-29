package com.onyxlens.helix.ui.tree

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onyxlens.helix.core.auth.AuthManager
import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.core.model.AuthentikConfig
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
import com.onyxlens.helix.ui.settings.SettingsSection
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.TreeViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Tree Full Space with the Settings tab open. Banners are faked here the way FullSpaceLayout composes them: in the
 * Tree panel while it is visible, or in the tabs panel once the Tree panel is hidden.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1200dp-h900dp")
class TreeFullSpaceSettingsErrorTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val desktop = TermixHost(id = 20L, name = "desktop", ip = "192.0.2.20")
    private val auth = FakeAuthManager().apply { _sessionState.value = AuthSessionState(isAuthenticated = true) }
    private var saveFailure: Throwable? = null
    private var refreshFailure: Throwable? = null
    private val authManager = object : AuthManager by auth {
        override suspend fun refreshOutpostCookies(force: Boolean): Result<AuthSessionState> =
            refreshFailure?.let { Result.failure(it) } ?: auth.refreshOutpostCookies(force)

        override suspend fun updateConfig(config: AuthentikConfig) {
            saveFailure?.let { throw it }
            auth.updateConfig(config)
        }
    }
    private val tree = TreeViewModel(FakeWorkspaceTreeRepository())
    private lateinit var wiring: TreeWiring
    private var treePanelShown by mutableStateOf(true)

    @After
    fun tearDown() = scope.cancel()

    private fun show(treePanelVisible: Boolean) {
        treePanelShown = treePanelVisible
        val dashboard = DashboardViewModel(
            authManager = authManager,
            repository = FakeHomelabRepository().apply { _hosts.value = listOf(desktop) },
            displayBackendDetector = DisplayBackendDetector(FakeSpatialProbe()),
        )
        val terminal = TerminalViewModel(
            FakeTerminalTransport(),
            FakeWorkspaceTreeRepository(),
            TerminalBufferRegistry(scope),
        )
        val stream = StreamViewModel(FakeMoonlightStreamClient(), FakeClipboardBridge())
        composeRule.setContent {
            HelixTheme {
                val dashState by dashboard.uiState.collectAsStateWithLifecycle()
                val treeState by tree.uiState.collectAsStateWithLifecycle()
                wiring = rememberTreeWiring(
                    dashboardViewModel = dashboard,
                    dashboardUiState = dashState,
                    terminalViewModel = terminal,
                    streamViewModel = stream,
                    treeViewModel = tree,
                    treeUiState = treeState,
                    monitoringViewModel = null,
                    settingsProblemInBanner = treeProblemBannerOnScreen(
                        inFullSpace = true,
                        treeVisible = treePanelShown,
                        tabsVisible = true,
                    ),
                )
                Column(Modifier.fillMaxSize()) {
                    if (treePanelShown) dashState.errorMessage?.let { Text(it) }
                    Column(Modifier.weight(1f).fillMaxWidth()) {
                        if (!treePanelShown) dashState.errorMessage?.let { Text(it) }
                        wiring.tabsPane(Modifier.weight(1f).fillMaxWidth(), null)
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun openServers() {
        composeRule.runOnIdle { wiring.openSettings(SettingsSection.SERVERS) }
        composeRule.waitForIdle()
    }

    private fun failSave() {
        composeRule
            .onNodeWithContentDescription("Termix")
            .performScrollTo()
            .performTextReplacement("https://new.example.com")
        saveFailure = IOException("disk full")
        composeRule.onNodeWithText("Save").performScrollTo().performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun theBannerOnScreenCheckMatchesTheRealLayouts() {
        assertTrue(treeProblemBannerOnScreen(inFullSpace = false, treeVisible = false, tabsVisible = false))
        assertTrue(treeProblemBannerOnScreen(inFullSpace = false, treeVisible = true, tabsVisible = true))
        assertTrue(treeProblemBannerOnScreen(inFullSpace = true, treeVisible = true, tabsVisible = false))
        assertTrue(treeProblemBannerOnScreen(inFullSpace = true, treeVisible = false, tabsVisible = true))
        assertFalse(treeProblemBannerOnScreen(inFullSpace = true, treeVisible = false, tabsVisible = false))
    }

    @Test
    fun withTheTreePanelVisible_aFailedSave_showsTheLineOnce() {
        show(treePanelVisible = true)
        openServers()
        failSave()
        composeRule.onAllNodesWithText(SAVE_ERROR).assertCountEquals(1)
        composeRule.onNodeWithContentDescription("Dismiss error").assertDoesNotExist()
    }

    @Test
    fun withTheTreePanelHidden_aFailedSave_showsTheLineOnceInTheTabsPanel() {
        show(treePanelVisible = false)
        openServers()
        failSave()
        composeRule.onAllNodesWithText(SAVE_ERROR).assertCountEquals(1)
        composeRule.onNodeWithContentDescription("Dismiss error").assertDoesNotExist()
    }

    @Test
    fun withTheTreePanelHidden_aFailedRefresh_showsTheLineOnceInTheTabsPanel() {
        show(treePanelVisible = false)
        composeRule.runOnIdle { wiring.openSettings(SettingsSection.ACCOUNT) }
        composeRule.waitForIdle()
        refreshFailure = IOException("no answer")
        composeRule.onNodeWithText("Refresh session").performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("no answer").assertCountEquals(1)
        composeRule.onNodeWithContentDescription("Dismiss error").assertDoesNotExist()
    }

    @Test
    fun togglingTheTreePanel_withAFailureOnScreen_keepsTheLineOnce() {
        show(treePanelVisible = true)
        openServers()
        failSave()
        composeRule.onAllNodesWithText(SAVE_ERROR).assertCountEquals(1)
        composeRule.onNodeWithContentDescription("Dismiss error").assertDoesNotExist()

        composeRule.runOnIdle { treePanelShown = false }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText(SAVE_ERROR).assertCountEquals(1)
        composeRule.onNodeWithContentDescription("Dismiss error").assertDoesNotExist()

        composeRule.runOnIdle { treePanelShown = true }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText(SAVE_ERROR).assertCountEquals(1)
        composeRule.onNodeWithContentDescription("Dismiss error").assertDoesNotExist()
    }

    private companion object {
        const val SAVE_ERROR = "The addresses are not saved. disk full"
    }
}
