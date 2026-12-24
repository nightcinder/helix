package com.onyxlens.helix.ui.panels

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.lifecycleScope
import com.onyxlens.helix.core.model.DockerContainer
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
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The bell of the phone and of Home Space opens Workspace at its alerts, and never a window. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1000dp-h800dp")
class PanelsAlertsTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val repo = FakeWorkspaceTreeRepository()
    /** Under the title of the alerts, on every width. */
    private val alertList = hasText("Not checked yet")

    private fun pressBell() = composeRule.onNodeWithContentDescription("Alerts", substring = true).performClick()

    @Test
    fun theBell_opensWorkspaceAtItsAlerts_withoutAWindow() {
        show()
        composeRule.onNode(alertList).assertDoesNotExist()
        pressBell()
        composeRule.onNode(alertList).assertExists()
        // A dialog would be a second root.
        composeRule.onNode(isRoot()).assertExists()
    }

    @Test
    fun theBell_closesTheLogsThatCoverTheAlerts() {
        val workspace = show()
        workspace.viewContainerLogs(DockerContainer(id = "c1", name = "loki"))
        composeRule.waitForIdle()
        pressBell()
        composeRule.onNode(alertList).assertExists()
        assertNull(workspace.uiState.value.page)
    }

    @Test
    fun theBell_asksBeforeItDropsUnsavedText() {
        val workspace = show()
        workspace.openCompose("core-stack")
        composeRule.waitForIdle()
        workspace.pages.edit("changed")
        pressBell()
        // A second press is not an answer to the question.
        pressBell()
        composeRule.onNode(alertList).assertDoesNotExist()
        composeRule.onNodeWithText("Discard").performClick()
        composeRule.onNode(alertList).assertExists()
    }

    private fun show(): WorkspaceViewModel {
        val workspace = WorkspaceViewModel(repo)
        val stream = StreamViewModel(FakeMoonlightStreamClient(), FakeClipboardBridge())
        val buffers = TerminalBufferRegistry(composeRule.activity.lifecycleScope)
        val displays = DisplayBackendDetector(FakeSpatialProbe())
        val dashboard = DashboardViewModel(
            authManager = FakeAuthManager(),
            repository = FakeHomelabRepository().apply {
                _hosts.value = listOf(TermixHost(id = 1L, name = "core", ip = "192.0.2.10"))
            },
            displayBackendDetector = displays,
        )
        val terminal = TerminalViewModel(FakeTerminalTransport(), repo, buffers)
        val spatial = SpatialViewModel(displays)
        composeRule.setContent {
            HelixTheme {
                HelixPanelsHost(
                    dashboardViewModel = dashboard,
                    terminalViewModel = terminal,
                    workspaceViewModel = workspace,
                    streamViewModel = stream,
                    spatialViewModel = spatial,
                    initialArea = CockpitArea.STREAM,
                    onDetachWindow = {},
                    onRequestFullSpace = {},
                    onRequestHomeSpace = {},
                )
            }
        }
        workspace.selectHost(1L)
        composeRule.waitForIdle()
        return workspace
    }
}
