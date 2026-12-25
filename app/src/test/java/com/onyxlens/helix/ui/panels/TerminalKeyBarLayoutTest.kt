package com.onyxlens.helix.ui.panels

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.lifecycle.lifecycleScope
import com.onyxlens.helix.core.model.TerminalConnectionState
import com.onyxlens.helix.core.model.TerminalProblem
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.terminal.TerminalBufferRegistry
import com.onyxlens.helix.ui.FakeWorkspaceTreeRepository
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.terminal.PlayedTransport
import com.onyxlens.helix.ui.terminal.TerminalScreen
import com.onyxlens.helix.ui.theme.HelixFormFactor
import com.onyxlens.helix.ui.theme.HelixTheme
import com.onyxlens.helix.ui.theme.LocalHelixFormFactor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private val HEADSET_WINDOW = DpSize(720.dp, 540.dp)
private val LOW_WINDOW = DpSize(640.dp, 340.dp)
private val LOW_CONNECTED_WINDOW = DpSize(640.dp, 260.dp)
private const val PROMPT = "user@core:~$"
private const val THREE_LINES = "cd /tmp\nls -la\npwd"

/** Terminal bar and low-window height on glasses and XR headsets. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1000dp-h1000dp-mdpi")
class TerminalKeyBarLayoutTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var size by mutableStateOf(HEADSET_WINDOW)
    private val transport = PlayedTransport()
    private lateinit var terminal: TerminalViewModel
    private lateinit var tab: String

    @Before
    fun show() {
        val workspaces = FakeWorkspaceTreeRepository()
        val core = TermixHost(id = 1L, name = "core", ip = "192.0.2.10")
        terminal = TerminalViewModel(
            transport,
            workspaces,
            TerminalBufferRegistry(composeRule.activity.lifecycleScope),
        )
        composeRule.setContent {
            Box(Modifier.requiredSize(size)) {
                CompositionLocalProvider(LocalHelixFormFactor provides HelixFormFactor.Xr) {
                    HelixTheme {
                        TerminalScreen(
                            viewModel = terminal,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
        composeRule.runOnIdle { tab = terminal.openHostSshTab(core) }
        composeRule.waitForIdle()
        transport.says(tab, TerminalConnectionState.Connected)
        transport.prints(tab, PROMPT)
        composeRule.waitUntil { !terminal.uiState.value.activeSnapshot?.visibleText.isNullOrBlank() }
        composeRule.waitForIdle()
    }

    @Test
    fun barHoldsOnlyWriteCopyPasteTmuxInOneRow() {
        val row = listOf("Write", "Copy", "Paste", "tmux").map { label ->
            composeRule.onNodeWithText(label).assertIsDisplayed().getUnclippedBoundsInRoot()
        }
        val top = row.first().top
        row.forEach { bounds ->
            assertEquals(top.value, bounds.top.value, 1f)
            assertTrue("expected target >= 48dp, got $bounds", bounds.height >= 47.9.dp)
        }
        val removed = listOf("Tab", "Ctrl", "Alt", "Esc", "^C", "Home", "End", "PgUp", "PgDn", "More")
        removed.forEach { label -> composeRule.onNodeWithText(label).assertDoesNotExist() }
        listOf("Left", "Down", "Up", "Right").forEach { desc ->
            composeRule.onNodeWithContentDescription(desc).assertDoesNotExist()
        }
    }

    @Test
    fun lowHeadsetOrGlassesWindow_keepsPromptLineAndBarInSight() {
        composeRule.runOnIdle {
            size = LOW_WINDOW
            transport.says(tab, TerminalConnectionState.Error, TerminalProblem.LOST)
            terminal.drafts.fieldOpen = true
            terminal.drafts.write(tab, THREE_LINES)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithContentDescription("Command").assertIsDisplayed()
        listOf("Write", "Copy", "Paste", "tmux").forEach { label ->
            val bounds = composeRule.onNodeWithText(label).assertIsDisplayed().getBoundsInRoot()
            assertTrue("$label clipped at bottom: $bounds", bounds.bottom <= LOW_WINDOW.height + 1.dp)
        }
        composeRule.onNodeWithContentDescription("Command").assertIsDisplayed()
        listOf("Write", "Copy", "Paste", "tmux").forEach { label ->
            val bounds = composeRule.onNodeWithText(label).assertIsDisplayed().getBoundsInRoot()
            assertTrue("$label clipped at bottom: $bounds", bounds.bottom <= LOW_WINDOW.height + 1.dp)
        }
        val prompt = composeRule.onNode(hasText(PROMPT, substring = true)).assertIsDisplayed().getBoundsInRoot()
        assertTrue("expected >= 18dp prompt line visible, got $prompt", prompt.height >= 18.dp)
        assertTrue("prompt clipped at bottom: $prompt", prompt.bottom <= LOW_WINDOW.height + 1.dp)

        // Connected in an even lower window (tabs + 3-line Write + bar): prompt line still stays in sight.
        composeRule.runOnIdle {
            size = LOW_CONNECTED_WINDOW
            transport.says(tab, TerminalConnectionState.Connected)
        }
        composeRule.waitForIdle()
        val lowPrompt = composeRule.onNode(hasText(PROMPT, substring = true)).assertIsDisplayed().getBoundsInRoot()
        assertTrue("expected >= 18dp prompt line visible, got $lowPrompt", lowPrompt.height >= 18.dp)
        assertTrue("prompt clipped at bottom: $lowPrompt", lowPrompt.bottom <= LOW_CONNECTED_WINDOW.height + 1.dp)
    }
}
