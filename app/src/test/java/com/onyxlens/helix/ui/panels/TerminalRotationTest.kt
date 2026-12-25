package com.onyxlens.helix.ui.panels

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.onyxlens.helix.core.api.HomelabRepository
import com.onyxlens.helix.core.model.SnippetExecutionResult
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
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.SpatialViewModel
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private val PORTRAIT = DpSize(426.dp, 900.dp)
private val LANDSCAPE = DpSize(980.dp, 426.dp)

/** The whole phone layout, turned while it is in use. Every state is taken through both directions. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1000dp-h1000dp-mdpi")
class TerminalRotationTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var size by mutableStateOf(PORTRAIT)
    private val transport = FakeTerminalTransport()
    private lateinit var terminal: TerminalViewModel
    private val homelab = FakeHomelabRepository().apply {
        _hosts.value = listOf(TermixHost(id = 1L, name = "core"), TermixHost(id = 2L, name = "lab"))
        _snippets.value = listOf(
            TermixSnippet(id = 7L, name = "Uptime", command = "uptime"),
            TermixSnippet(id = 8L, name = "Disk space", command = "df"),
        )
    }

    /** While it is there, a run waits for it. */
    private var gate: CompletableDeferred<Unit>? = null
    private val repository = object : HomelabRepository by homelab {
        override suspend fun executeSnippet(
            snippetId: Long,
            hostId: Long,
            resolveSecretsFirst: Boolean,
        ): Result<SnippetExecutionResult> {
            gate?.await()
            return homelab.executeSnippet(snippetId, hostId, resolveSecretsFirst)
        }
    }

    @Before
    fun show() {
        val workspaces = FakeWorkspaceTreeRepository()
        val displays = DisplayBackendDetector(FakeSpatialProbe())
        val dashboard = DashboardViewModel(FakeAuthManager(), repository, displays)
        val buffers = TerminalBufferRegistry(composeRule.activity.lifecycleScope)
        terminal = TerminalViewModel(transport, workspaces, buffers)
        val workspace = WorkspaceViewModel(workspaces)
        val stream = StreamViewModel(FakeMoonlightStreamClient(), FakeClipboardBridge())
        val spatial = SpatialViewModel(displays)
        composeRule.setContent {
            HelixTheme {
                Box(Modifier.requiredSize(size)) {
                    HelixPanelsHost(
                        dashboardViewModel = dashboard,
                        terminalViewModel = terminal,
                        workspaceViewModel = workspace,
                        streamViewModel = stream,
                        spatialViewModel = spatial,
                        initialArea = CockpitArea.TERMINAL,
                        onDetachWindow = {},
                        onRequestFullSpace = {},
                        onRequestHomeSpace = {},
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun turn() {
        composeRule.runOnIdle { size = if (size == PORTRAIT) LANDSCAPE else PORTRAIT }
        composeRule.waitForIdle()
    }

    /** A host to run on. Workspace has rows with the same names beside it. */
    private fun chip(host: String) = composeRule.onNode(
        hasText(host) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox),
    )

    private fun search() = composeRule.onNode(hasSetTextAction() and hasText("up", substring = true))

    @Test
    fun theTerminalKeepsTheKeyboard_throughBothTurns() {
        composeRule.runOnIdle { terminal.openHostSshTab(TermixHost(id = 1L, name = "core")) }
        composeRule.waitForIdle()
        repeat(3) {
            transport.lastSentInput = null
            composeRule.onNode(isFocused()).performKeyInput { pressKey(Key.A) }
            composeRule.waitForIdle()
            assertEquals("at $size", "a", transport.lastSentInput?.second)
            turn()
        }
    }

    private fun click(label: String) {
        composeRule.onNodeWithText(label).performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun theHostAndTheSearchText_surviveBothTurns_andRunGoesThere() {
        click("Snippets")
        composeRule.onNodeWithText("Search snippets").performTextInput("up")
        chip("lab").performClick()
        repeat(3) {
            turn()
            chip("lab").assertIsSelected()
            search().assertIsFocused()
            homelab.executeSnippetCalledWith = null
            click("Run")
            assertEquals("at $size", 7L to 2L, homelab.executeSnippetCalledWith)
        }
    }

    @Test
    fun aHostPickedInLandscape_isThereInPortrait_alsoWhenWorkspaceWasInFront() {
        click("Workspace")
        turn()
        click("Snippets")
        chip("lab").performClick()
        turn()
        composeRule.onNodeWithText("Search snippets").assertExists()
        chip("lab").assertIsSelected()
    }

    @Test
    fun theOpenQuestion_survivesBothTurns() {
        click("Snippets")
        chip("lab").performClick()
        homelab._hosts.value = homelab._hosts.value.take(1)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Search snippets").performTextInput("up")
        click("Run")
        repeat(2) {
            turn()
            composeRule.onNodeWithText("Choose a host for Uptime").assertExists()
            assertNull("nothing ran", homelab.executeSnippetCalledWith)
        }
    }

    @Test
    fun aRun_goesOnThroughATurn_andSaysWhereItEnded() {
        val running = CompletableDeferred<Unit>().also { gate = it }
        click("Snippets")
        chip("lab").performClick()
        composeRule.onNodeWithText("Search snippets").performTextInput("up")
        click("Run")
        turn()
        assertNull(homelab.executeSnippetCalledWith)
        composeRule.runOnIdle { running.complete(Unit) }
        composeRule.waitForIdle()
        assertEquals(7L to 2L, homelab.executeSnippetCalledWith)
        composeRule.onNodeWithText("Uptime finished on lab").assertExists()
        turn()
        composeRule.onNodeWithText("Uptime finished on lab").assertExists()
        chip("lab").assertIsSelected()
    }
}
