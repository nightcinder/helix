package com.onyxlens.helix.ui.terminal

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import com.onyxlens.helix.core.model.TerminalConnectionState
import com.onyxlens.helix.core.model.TerminalProblem
import com.onyxlens.helix.core.model.TerminalTabState
import com.onyxlens.helix.core.model.TerminalTarget
import com.onyxlens.helix.terminal.TerminalBufferRegistry
import com.onyxlens.helix.ui.FakeWorkspaceTreeRepository
import com.onyxlens.helix.ui.state.TerminalKeysWish
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val ESCAPE = "\u001B"
private const val OTHER_FIELD = "other_field"

/** Focus ownership table for TerminalKeysWish: nothing steals focus unless the user asked for it. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h800dp")
class TerminalKeysWishTableTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val transport = PlayedTransport()
    private val repo = FakeWorkspaceTreeRepository()
    private val viewModel by lazy { TerminalViewModel(transport, repo, TerminalBufferRegistry(scope)) }
    private var otherText by mutableStateOf("")

    @After
    fun tearDown() = scope.cancel()

    private fun showWithOtherField() {
        composeRule.setContent {
            HelixTheme {
                Column {
                    BasicTextField(otherText, { otherText = it }, Modifier.fillMaxWidth().testTag(OTHER_FIELD))
                    TerminalScreen(viewModel)
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun addRestoredTab(
        id: String,
        state: TerminalConnectionState = TerminalConnectionState.Connected,
    ) {
        val target = TerminalTarget.SshHost(hostId = 1L, hostName = id)
        repo.upsertTerminalTab(TerminalTabState(id = id, title = id, target = target, state = state))
        composeRule.waitForIdle()
    }

    private fun focusOther() {
        composeRule.onNodeWithTag(OTHER_FIELD).performClick().assertIsFocused()
    }

    private fun escapeSent(): List<Pair<String, String>> {
        transport.sent.clear()
        composeRule.onRoot().performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        return transport.sent.toList()
    }

    @Test
    fun keysWish_isOneShotAndDroppable() {
        val wish = TerminalKeysWish()
        assertFalse(wish.asked)
        assertFalse(wish.take())

        wish.ask()
        assertTrue(wish.asked)
        assertTrue(wish.take())
        assertFalse(wish.asked)
        assertFalse(wish.take())

        wish.ask()
        wish.drop()
        assertFalse(wish.asked)
        assertFalse(wish.take())
    }

    @Test
    fun nonUserEvents_neverStealFocusFromAnotherField() {
        addRestoredTab("core")
        showWithOtherField()
        focusOther()

        // Background tab arrives
        addRestoredTab("nas")
        composeRule.onNodeWithTag(OTHER_FIELD).assertIsFocused()
        assertEquals(emptyList<Pair<String, String>>(), escapeSent())

        // showTab (programmatic, e.g. from Tree tab sync)
        composeRule.runOnIdle { viewModel.showTab("nas") }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(OTHER_FIELD).assertIsFocused()
        assertEquals(emptyList<Pair<String, String>>(), escapeSent())

        // Auto reconnect cycle
        transport.says("nas", TerminalConnectionState.Reconnecting, TerminalProblem.LOST)
        composeRule.waitForIdle()
        transport.says("nas", TerminalConnectionState.Connected)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(OTHER_FIELD).assertIsFocused()

        // Failed trySendInput opens Write field by itself — must NOT take focus
        transport.taking = false
        viewModel.sendInput("ls")
        composeRule.waitForIdle()
        assertTrue(viewModel.drafts.fieldOpen)
        composeRule.onNodeWithTag(OTHER_FIELD).assertIsFocused()
    }

    @Test
    fun selectingLockedTab_dropsWishSoLaterUnlockDoesNotStealFocus() {
        addRestoredTab("core", TerminalConnectionState.DataExpired)
        showWithOtherField()
        composeRule.runOnIdle { viewModel.selectTab("core") }
        composeRule.waitForIdle()
        assertFalse("LockedSession must drop unasked wish", viewModel.keysWish.asked)

        focusOther()
        transport.says("core", TerminalConnectionState.Connected)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(OTHER_FIELD).assertIsFocused()
        assertEquals(emptyList<Pair<String, String>>(), escapeSent())
    }

    @Test
    fun signInFailedThenLeavingLockedPage_dropsWish() {
        addRestoredTab("core", TerminalConnectionState.DataExpired)
        showWithOtherField()
        composeRule.onNodeWithText("Sign in again").performClick()
        composeRule.waitForIdle()
        assertTrue(viewModel.keysWish.asked)

        transport.says("core", TerminalConnectionState.DataExpired, TerminalProblem.SIGN_IN_FAILED)
        composeRule.waitForIdle()
        focusOther()
        assertFalse(viewModel.keysWish.asked)

        transport.says("core", TerminalConnectionState.Connected)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(OTHER_FIELD).assertIsFocused()
    }

    @Test
    fun userOpenDockerConsole_takesFocus() {
        showWithOtherField()
        focusOther()
        val id = viewModel.openDockerConsoleTab(1L, "core", "c1", "web")
        composeRule.waitForIdle()
        transport.says(id, TerminalConnectionState.Connected)
        composeRule.waitForIdle()
        assertEquals(listOf(id to ESCAPE), escapeSent())
    }

    @Test
    fun toggleWriteOpenAndClose_movesFocusToFieldAndBack() {
        addRestoredTab("core")
        showWithOtherField()
        focusOther()
        composeRule.onNodeWithText("Write").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Command").assertIsFocused()

        composeRule.onNodeWithText("Write").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("core" to ESCAPE), escapeSent())
    }

    @Test
    fun closingLockedTabAfterSignIn_shouldNotStealFocusToRestoredTab() {
        val localVm = TerminalViewModel(transport, repo, TerminalBufferRegistry(scope))
        addRestoredTab("core", TerminalConnectionState.DataExpired)
        addRestoredTab("nas", TerminalConnectionState.Connected)
        localVm.showTab("core")
        localVm.signInAgain()
        assertTrue(localVm.keysWish.asked)
        localVm.closeTab("core")
        assertFalse("closeTab should drop pending wish", localVm.keysWish.asked)
    }

    @Test
    fun signOut_shouldDropPendingKeysWish() {
        val localVm = TerminalViewModel(transport, repo, TerminalBufferRegistry(scope))
        addRestoredTab("core", TerminalConnectionState.DataExpired)
        localVm.signInAgain()
        assertTrue(localVm.keysWish.asked)
        repo.clearWorkspace()
        assertFalse("sign-out should drop keysWish", localVm.keysWish.asked)
    }

    @Test
    fun wishBelongsToItsTab_andCannotBeTakenByAnotherOrSurviveRemoteClose() {
        val wish = TerminalKeysWish()
        wish.ask("core")
        assertFalse(wish.take("nas"))
        assertTrue(wish.asked)
        assertTrue(wish.take("core"))
        assertFalse(wish.asked)

        val localVm = TerminalViewModel(transport, repo, TerminalBufferRegistry(scope))
        addRestoredTab("core", TerminalConnectionState.DataExpired)
        addRestoredTab("nas", TerminalConnectionState.Connected)
        localVm.showTab("core")
        localVm.signInAgain()
        assertTrue(localVm.keysWish.asked)
        repo.closeTerminalTab("core")
        assertFalse("remote close should drop wish for closed tab", localVm.keysWish.asked)
    }
}
