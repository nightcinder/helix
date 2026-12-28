package com.onyxlens.helix.ui.terminal

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import com.onyxlens.helix.core.model.TerminalConnectionState
import com.onyxlens.helix.core.model.TerminalProblem
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.terminal.TerminalBufferRegistry
import com.onyxlens.helix.ui.FakeWorkspaceTreeRepository
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** On a phone, the narrowest place the terminal is shown in. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp")
class TerminalScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val transport = PlayedTransport()
    private lateinit var viewModel: TerminalViewModel
    private lateinit var tab: String

    @After
    fun tearDown() = scope.cancel()

    private fun open(state: TerminalConnectionState, problem: TerminalProblem? = null, message: String? = null) {
        viewModel = TerminalViewModel(transport, FakeWorkspaceTreeRepository(), TerminalBufferRegistry(scope))
        composeRule.setContent { HelixTheme { TerminalScreen(viewModel) } }
        tab = viewModel.openHostSshTab(TermixHost(id = 1L, name = "core", ip = "192.0.2.10"))
        composeRule.waitForIdle()
        say(state, problem, message)
    }

    private fun say(state: TerminalConnectionState, problem: TerminalProblem? = null, message: String? = null) {
        transport.says(tab, state, problem, message)
        composeRule.waitForIdle()
    }

    private fun click(label: String) {
        composeRule.onNodeWithText(label).performClick()
        composeRule.waitForIdle()
    }

    private fun clipboard() = RuntimeEnvironment.getApplication()
        .getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    @Test
    fun withoutASession_itSaysSo() {
        viewModel = TerminalViewModel(transport, FakeWorkspaceTreeRepository(), TerminalBufferRegistry(scope))
        composeRule.setContent { HelixTheme { TerminalScreen(viewModel) } }
        composeRule.onNodeWithText("No terminal is open. Open one from a host.").assertIsDisplayed()
        composeRule.onNodeWithText("Write").assertDoesNotExist()
        composeRule.onNodeWithText("tmux").assertDoesNotExist()
    }

    @Test
    fun aConnectionThatIsNotThereYet_neverLooksConnected() {
        open(TerminalConnectionState.Connecting)
        composeRule.onNodeWithText("Connecting to core").assertIsDisplayed()
        composeRule.onNode(hasText("Connected.", substring = true)).assertDoesNotExist()
        composeRule.onNodeWithText("Reconnect").assertDoesNotExist()

        composeRule.mainClock.advanceTimeBy(SLOW_CONNECT_MS + 1_000)
        composeRule.onNode(hasText("No answer yet", substring = true)).assertIsDisplayed()

        say(TerminalConnectionState.Connected)
        composeRule.onNodeWithText("Connecting to core").assertDoesNotExist()
    }

    @Test
    fun aLostConnection_keepsTheText_andReconnectAsksOnce() {
        open(TerminalConnectionState.Connected)
        click("Write")
        composeRule.onNodeWithContentDescription("Command").performTextInput("docker ps")
        say(TerminalConnectionState.Reconnecting, TerminalProblem.LOST)

        composeRule.onNodeWithText("Lost the connection to core").assertIsDisplayed()
        composeRule.onNode(hasText("What you wrote is still here", substring = true)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Command").assertTextContains("docker ps")
        composeRule.onNodeWithText("Send").assertIsNotEnabled()
        click("Reconnect")
        assertEquals(listOf(tab), transport.reconnected)

        say(TerminalConnectionState.Connected)
        composeRule.onNodeWithContentDescription("Command").assertTextContains("docker ps")
        assertTrue("nothing is sent by itself", transport.sent.isEmpty())
        composeRule.onNodeWithText("Send").assertIsEnabled()
        click("Send")
        assertEquals(listOf(tab to "docker ps\r"), transport.sent)
    }

    @Test
    fun enterWithoutAShell_beginsTheNextLine_andNothingIsSentByItself() {
        open(TerminalConnectionState.Disconnected, TerminalProblem.ENDED)
        click("Write")
        val field = composeRule.onNodeWithContentDescription("Command")
        field.performTextInput("cd /tmp")
        field.performImeAction()
        composeRule.waitForIdle()
        field.performTextInput("ls")
        composeRule.waitForIdle()
        field.assertTextContains("cd /tmp\nls")

        say(TerminalConnectionState.Connected)
        field.assertTextContains("cd /tmp\nls")
        assertTrue("nothing is sent by itself", transport.sent.isEmpty())
        click("Send")
        assertEquals(listOf(tab to "cd /tmp\nls\r"), transport.sent)
    }

    @Test
    fun oneWriteFieldPerSession_aMovedCursorDoesNotFollowIntoAnotherTab() {
        open(TerminalConnectionState.Connected)
        val first = tab
        val second = viewModel.openHostSshTab(TermixHost(id = 2L, name = "nas", ip = "192.0.2.20"))
        composeRule.waitForIdle()
        composeRule.runOnIdle { viewModel.selectTab(first) }
        composeRule.waitForIdle()
        click("Write")
        composeRule.runOnIdle {
            viewModel.drafts.write(first, "abc")
            viewModel.drafts.write(second, "abc")
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Command").performTextInputSelection(TextRange(0))

        composeRule.runOnIdle { viewModel.selectTab(second) }
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Command").performTextInput("Z")
        composeRule.waitForIdle()
        assertEquals("abcZ", viewModel.drafts.textOf(second))
    }

    @Test
    fun aRefusedLogin_showsTheReason() {
        open(TerminalConnectionState.Error, TerminalProblem.REFUSED, "Permission denied")
        composeRule.onNodeWithText("No shell on core").assertIsDisplayed()
        composeRule.onNodeWithText("Permission denied.").assertIsDisplayed()
    }

    @Test
    fun aLockedKey_hasOnlySignInAgain_andTheShellComesBack() {
        open(TerminalConnectionState.DataExpired)
        composeRule.onNodeWithText("The terminal key is locked").assertIsDisplayed()
        composeRule.onNodeWithText("Reconnect").assertDoesNotExist()
        composeRule.onNodeWithText("tmux").assertDoesNotExist()
        click("Sign in again")
        assertEquals(1, transport.signIns)

        say(TerminalConnectionState.Reconnecting, TerminalProblem.SIGNING_IN)
        composeRule.onNodeWithText("Sign in again").assertIsNotEnabled()
        say(TerminalConnectionState.Connected)
        composeRule.onNodeWithText("The terminal key is locked").assertDoesNotExist()
        composeRule.onNodeWithText("tmux").assertIsEnabled()
    }

    @Test
    fun theBarHoldsWriteCopyPasteAndTmuxInOneRow() {
        open(TerminalConnectionState.Connected)
        val shown = listOf("Write", "Copy", "Paste", "tmux").map { label ->
            val bounds = composeRule.onNodeWithText(label).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue("$label ends at ${bounds.right}", bounds.right <= 360.dp)
            assertTrue("$label is ${bounds.height} high", bounds.height >= 47.9.dp)
            bounds
        }
        val rowTop = shown.first().top
        shown.forEach { assertEquals(rowTop.value, it.top.value, 1f) }
        listOf("Tab", "Ctrl", "Alt", "Esc", "^C", "Home", "End", "PgUp", "PgDn", "More").forEach { removed ->
            composeRule.onNodeWithText(removed).assertDoesNotExist()
        }
        click("tmux")
        assertEquals(1, transport.tmux.size)
    }

    @Test
    fun tmuxNeedsAShell_butWriteCopyAndPasteDoNot() {
        open(TerminalConnectionState.Error, TerminalProblem.NO_CONNECTION)
        composeRule.onNodeWithText("tmux").assertIsNotEnabled()
        composeRule.onNodeWithText("Write").assertIsEnabled()
        composeRule.onNodeWithText("Copy").assertIsEnabled()
        composeRule.onNodeWithText("Paste").assertIsEnabled()
    }

    @Test
    fun copyTakesWhatIsOnTheScreen_andPasteSendsTheClipboard() {
        open(TerminalConnectionState.Connected)
        click("Copy")
        composeRule.onNodeWithText("Nothing to copy").assertIsDisplayed()

        clipboard().setPrimaryClip(ClipData.newPlainText("test", "uptime"))
        click("Paste")
        composeRule.onNodeWithText("Pasted").assertIsDisplayed()
        assertEquals(listOf(tab to "uptime"), transport.sent)

        transport.prints(tab, "load average 0.81")
        composeRule.waitUntil { !viewModel.uiState.value.activeSnapshot?.visibleText.isNullOrBlank() }
        composeRule.mainClock.advanceTimeBy(3_000)
        click("Copy")
        composeRule.onNodeWithText("Copied").assertIsDisplayed()
        assertEquals("load average 0.81", clipboard().primaryClip?.getItemAt(0)?.text?.toString())
    }

    private fun copied() = clipboard().primaryClip?.getItemAt(0)?.text?.toString().orEmpty()

    @Test
    fun copyTakesTheLinesInView_alsoAfterScrollingUp() {
        open(TerminalConnectionState.Connected)
        transport.prints(tab, (1..200).joinToString("\r\n") { "line $it." })
        composeRule.waitUntil { !viewModel.uiState.value.activeSnapshot?.visibleText.isNullOrBlank() }
        composeRule.waitForIdle()
        click("Copy")
        assertTrue(copied(), copied().endsWith("line 200.") && "line 1." !in copied().lines())

        composeRule.onNode(hasText("line 1.", substring = true)).performTouchInput {
            repeat(12) { swipeDown(startY = visibleSize.height * 0.2f, endY = visibleSize.height * 0.9f) }
        }
        composeRule.waitForIdle()
        click("Copy")
        assertTrue(copied(), copied().startsWith("line 1.\nline 2.") && "line 200." !in copied())
    }

    @Test
    fun copyTakesTheSelection_evenThoughTheButtonIsPressed() {
        open(TerminalConnectionState.Connected)
        transport.prints(tab, "alpha beta gamma")
        composeRule.waitUntil { !viewModel.uiState.value.activeSnapshot?.visibleText.isNullOrBlank() }
        composeRule.onNode(hasText("alpha", substring = true)).performMouseInput { doubleClick(Offset(5f, 5f)) }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Copy").performMouseInput { click() }
        composeRule.waitForIdle()
        assertEquals("alpha", copied())

        composeRule.waitForIdle()
        composeRule.onNodeWithText("Copied").performMouseInput { click() }
        composeRule.waitForIdle()
        assertEquals("nothing is selected any more", "alpha beta gamma", copied())
    }
}
