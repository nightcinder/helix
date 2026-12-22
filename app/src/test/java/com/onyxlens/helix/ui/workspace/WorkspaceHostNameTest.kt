package com.onyxlens.helix.ui.workspace

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.onyxlens.helix.core.model.DockerContainer
import com.onyxlens.helix.core.model.DockerStack
import com.onyxlens.helix.core.model.SftpEntry
import com.onyxlens.helix.core.model.TermixApiException
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.ui.FakeAuthManager
import com.onyxlens.helix.ui.FakeHomelabRepository
import com.onyxlens.helix.ui.FakeSpatialProbe
import com.onyxlens.helix.ui.FakeWorkspaceTreeRepository
import com.onyxlens.helix.ui.cockpit.WorkspaceOverviewPanel
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.WorkspaceUiState
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The host name on screen always belongs to the containers under it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w800dp-h1600dp")
class WorkspaceHostNameTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val core = TermixHost(id = 1L, name = "core", ip = "192.0.2.10")
    private val nas = TermixHost(id = 2L, name = "nas", ip = "192.0.2.30")

    @Test
    fun hostMissingFromTheList_isNotReplacedByAnotherHostsName() {
        val consoles = mutableListOf<Long>()
        val workspace = WorkspaceViewModel(FakeWorkspaceTreeRepository())
        composeRule.setContent {
            HelixTheme {
                WorkspaceTreeScreen(
                    viewModel = workspace,
                    uiState = WorkspaceUiState(
                        selectedHostId = nas.id,
                        containers = listOf(DockerContainer(id = "b", name = "on-nas", state = "running")),
                    ),
                    hosts = listOf(core),
                    onOpenDockerConsole = { hostId, _, _, _ -> consoles += hostId },
                )
            }
        }

        composeRule.onNodeWithText("on-nas").assertIsDisplayed()
        composeRule.onAllNodesWithText("core").assertCountEquals(0)
        composeRule.onNodeWithContentDescription("Console").performClick()
        assertTrue("a console must not open on another host", consoles.isEmpty())
    }

    @Test
    fun changingHost_neverDrawsTheOldStacksUnderTheNewName() {
        val repo = FakeWorkspaceTreeRepository().apply {
            _stacksByHost.value = mapOf(
                core.id to listOf(DockerStack(name = "core-stack")),
                nas.id to listOf(DockerStack(name = "nas-stack")),
            )
        }
        val dashboard = DashboardViewModel(
            authManager = FakeAuthManager(),
            repository = FakeHomelabRepository().apply { _hosts.value = listOf(core, nas) },
            displayBackendDetector = DisplayBackendDetector(FakeSpatialProbe()),
        )
        val workspace = WorkspaceViewModel(repo)
        composeRule.setContent {
            HelixTheme {
                WorkspaceOverviewPanel(
                    dashboardViewModel = dashboard,
                    workspaceViewModel = workspace,
                    onOpenAlerts = {},
                    onOpenDockerConsole = { _, _, _, _ -> },
                )
            }
        }
        composeRule.waitForIdle()
        assertHeadingMatchesStack()

        composeRule.mainClock.autoAdvance = false
        dashboard.selectHost(nas.id)
        repeat(FRAMES) {
            composeRule.mainClock.advanceTimeByFrame()
            assertHeadingMatchesStack()
        }
        composeRule.onNodeWithText("nas-stack").assertIsDisplayed()
    }

    @Test
    fun failedSave_isShownOverTheEditor_andCanBeClosed() {
        val repo = FakeWorkspaceTreeRepository()
        val workspace = WorkspaceViewModel(repo)
        composeRule.setContent {
            HelixTheme {
                val uiState by workspace.uiState.collectAsState()
                WorkspaceDialogs(viewModel = workspace, uiState = uiState)
            }
        }
        workspace.selectHost(core.id)
        workspace.openFile(SftpEntry(name = "test.txt", path = "/test.txt"))
        repo.failures = mapOf(core.id to TermixApiException.HttpError(httpStatus = 500, message = "disk full"))
        composeRule.onNodeWithText("Save").performClick()

        composeRule.onNodeWithText("disk full", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("OK").performClick()
        composeRule.onAllNodesWithText("disk full", substring = true).assertCountEquals(0)
        composeRule.onNodeWithText("Edit: test.txt").assertIsDisplayed()
    }

    /** Each host has a card, so the host named in the heading is the one whose name shows twice. */
    private fun assertHeadingMatchesStack() {
        val named = listOf(core, nas).filter {
            composeRule.onAllNodesWithText(it.name, ignoreCase = true).fetchSemanticsNodes().size == 2
        }.map { "${it.name}-stack" }
        val shown = listOf(core, nas).map { "${it.name}-stack" }.filter {
            composeRule.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue("heading $named, stacks $shown", named == shown && shown.size == 1)
    }

    private companion object {
        const val FRAMES = 6
    }
}
