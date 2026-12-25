package com.onyxlens.helix.ui.terminal

import android.view.KeyEvent
import android.view.View
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import com.onyxlens.helix.core.model.TerminalConnectionState
import com.onyxlens.helix.core.model.TerminalProblem
import com.onyxlens.helix.core.model.TerminalTabState
import com.onyxlens.helix.core.model.TerminalTarget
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val ESCAPE = "\u001B"
private const val OTHER = "other"

/** Who has the keyboard in the terminal. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h800dp")
class TerminalKeysTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val transport = PlayedTransport()
    private val repository = FakeWorkspaceTreeRepository()
    private val viewModel by lazy { TerminalViewModel(transport, repository, TerminalBufferRegistry(scope)) }
    private val core = TermixHost(id = 1L, name = "core")
    private var other by mutableStateOf("")

    @After
    fun tearDown() = scope.cancel()

    private lateinit var view: View

    /** A field of another panel, with the terminal under it. */
    private fun show() {
        composeRule.setContent {
            view = LocalView.current
            HelixTheme {
                Column {
                    BasicTextField(other, { other = it }, Modifier.fillMaxWidth().testTag(OTHER))
                    TerminalScreen(viewModel)
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun restoredTab(id: String): String {
        val target = TerminalTarget.SshHost(hostId = 1L, hostName = id)
        repository.upsertTerminalTab(
            TerminalTabState(id = id, title = id, target = target, state = TerminalConnectionState.Connected),
        )
        return id
    }

    private fun say(tab: String, state: TerminalConnectionState, problem: TerminalProblem? = null) {
        transport.says(tab, state, problem)
        composeRule.waitForIdle()
    }

    private fun goElsewhere() {
        composeRule.onNodeWithTag(OTHER).performClick().assertIsFocused()
    }

    private fun clickOn(label: String) {
        composeRule.onNodeWithText(label).performClick()
        composeRule.waitForIdle()
    }

    /** Not a click: the middle of a tab with a short name is its Close button. */
    private fun pickTab(name: String) {
        composeRule.onNodeWithText(name).performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
    }

    /** What the shells got since the last time, after one press of Escape. */
    private fun press(): List<Pair<String, String>> {
        transport.sent.clear()
        composeRule.onRoot().performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        return transport.sent.toList()
    }

    @Test
    fun aSessionThatSomebodyOpens_getsTheKeyboard() {
        show()
        goElsewhere()
        val tab = viewModel.openHostSshTab(core)
        composeRule.waitForIdle()
        say(tab, TerminalConnectionState.Connected)
        assertEquals(listOf(tab to ESCAPE), press())
    }

    @Test
    fun aSessionThatOpensByItself_leavesTheKeyboardAlone_untilSomebodyPicksIt() {
        show()
        goElsewhere()
        restoredTab("core")
        restoredTab("nas")
        composeRule.runOnIdle { viewModel.showTab("nas") }
        composeRule.onNodeWithTag(OTHER).assertIsFocused()
        assertEquals(emptyList<Pair<String, String>>(), press())
        clickOn("core")
        assertEquals(listOf("core" to ESCAPE), press())
    }

    @Test
    fun aTapAnywhereInTheTerminal_getsTheKeyboard() {
        restoredTab("core")
        show()
        val places = listOf(Offset(0.5f, 0.5f), Offset(0.9f, 0.7f), Offset(0.03f, 0.4f))
        for (rendered in listOf(false, true)) {
            if (rendered) {
                transport.prints("core", "hello")
                composeRule.waitUntil { !viewModel.uiState.value.activeSnapshot?.visibleText.isNullOrBlank() }
            }
            places.forEach { place ->
                goElsewhere()
                composeRule.onRoot().performTouchInput { click(Offset(width * place.x, height * place.y)) }
                composeRule.waitForIdle()
                assertEquals("a tap at $place, with text: $rendered", listOf("core" to ESCAPE), press())
            }
        }
    }

    @Test
    fun reconnect_getsTheKeyboard_butASessionThatComesBackByItselfDoesNot() {
        restoredTab("core")
        show()
        goElsewhere()
        say("core", TerminalConnectionState.Reconnecting, TerminalProblem.LOST)
        say("core", TerminalConnectionState.Connected)
        composeRule.onNodeWithTag(OTHER).assertIsFocused()

        say("core", TerminalConnectionState.Reconnecting, TerminalProblem.LOST)
        clickOn("Reconnect")
        say("core", TerminalConnectionState.Connected)
        assertEquals(listOf("core" to ESCAPE), press())
    }

    @Test
    fun withTheFieldOpen_reconnectLeadsToTheField() {
        restoredTab("core")
        show()
        clickOn("Write")
        goElsewhere()
        say("core", TerminalConnectionState.Reconnecting, TerminalProblem.LOST)
        clickOn("Reconnect")
        composeRule.onNodeWithContentDescription("Command").assertIsFocused()
    }

    @Test
    fun signInAgain_givesTheShellTheKeyboard_unlessSomebodyWentElsewhere() {
        restoredTab("core")
        show()
        for (leaves in listOf(false, true)) {
            goElsewhere()
            say("core", TerminalConnectionState.DataExpired)
            composeRule.onNodeWithTag(OTHER).assertIsFocused()
            clickOn("Sign in again")
            say("core", TerminalConnectionState.Reconnecting, TerminalProblem.SIGNING_IN)
            if (leaves) goElsewhere()
            say("core", TerminalConnectionState.Connected)
            val expected: List<Pair<String, String>> = if (leaves) emptyList() else listOf("core" to ESCAPE)
            assertEquals("went elsewhere: $leaves", expected, press())
        }
    }

    private fun field() = composeRule.onNodeWithContentDescription("Command")

    /** Presses Write, and types before Compose has had a frame to open the field. */
    private fun writeAndTypeAtOnce(vararg keys: Int) {
        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithText("Write").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.runOnUiThread {
            keys.forEach { key ->
                view.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
                view.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
            }
        }
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
    }

    @Test
    fun write_takesTheKeyboard_andTheShellSeesNoneOfIt() {
        restoredTab("core")
        show()
        pickTab("core")
        writeAndTypeAtOnce(KeyEvent.KEYCODE_L, KeyEvent.KEYCODE_ENTER)
        // The Enter was too early for the field to send it, so it starts the next line.
        field().assertIsFocused().assertTextContains("l\n").performTextInput("s")
        field().assertTextContains("l\ns")
        assertEquals(emptyList<Pair<String, String>>(), transport.sent.toList())

        clickOn("Write")
        assertEquals("closing it gives the terminal the keyboard", listOf("core" to ESCAPE), press())
    }

    @Test
    fun write_takesTheKeyboard_alsoWithoutAShell_andThroughADrop() {
        restoredTab("core")
        show()
        pickTab("core")
        say("core", TerminalConnectionState.Reconnecting, TerminalProblem.LOST)
        writeAndTypeAtOnce(KeyEvent.KEYCODE_L)
        field().assertIsFocused().assertTextContains("l")
        say("core", TerminalConnectionState.Connected)
        field().assertIsFocused().assertTextContains("l")
        say("core", TerminalConnectionState.Disconnected, TerminalProblem.ENDED)
        field().assertIsFocused().assertTextContains("l")
        assertEquals(emptyList<Pair<String, String>>(), transport.sent.toList())
    }

    @Test
    fun aLineThatBeginsBeforeTheShellIsUp_staysInOnePiece() {
        val ways = listOf<() -> Unit>(
            { composeRule.onRoot().performKeyInput { pressKey(Key.L) } },
            { composeRule.runOnIdle { viewModel.pasteText("l") } },
        )
        ways.forEachIndexed { index, begin ->
            if (index == 0) show()
            viewModel.drafts.fieldOpen = false
            val tab = viewModel.openHostSshTab(core)
            composeRule.waitForIdle()
            begin()
            composeRule.waitForIdle()
            say(tab, TerminalConnectionState.Connected)
            field().assertIsFocused().performTextInput("s")
            assertEquals("ls", viewModel.drafts.textOf(tab))
            assertEquals(emptyList<Pair<String, String>>(), transport.sent.toList())
        }
    }

    @Test
    fun aKeyInTheTerminal_beforeTheShellIsUp_leadsToTheField_alsoWhenThatIsOpenAlready() {
        restoredTab("core")
        show()
        pickTab("core")
        clickOn("Write")
        composeRule.onRoot().performTouchInput { click(Offset(width * 0.5f, height * 0.4f)) }
        composeRule.waitForIdle()
        say("core", TerminalConnectionState.Reconnecting, TerminalProblem.LOST)
        composeRule.onRoot().performKeyInput { pressKey(Key.L) }
        composeRule.waitForIdle()
        field().assertIsFocused().assertTextContains("l")
    }
}
