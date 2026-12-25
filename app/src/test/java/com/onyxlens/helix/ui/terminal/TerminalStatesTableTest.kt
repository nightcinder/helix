package com.onyxlens.helix.ui.terminal

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.onyxlens.helix.core.model.TerminalConnectionState
import com.onyxlens.helix.core.model.TerminalProblem
import com.onyxlens.helix.core.model.TerminalTabState
import com.onyxlens.helix.core.model.TerminalTarget
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.terminal.TerminalBufferRegistry
import com.onyxlens.helix.ui.FakeWorkspaceTreeRepository
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.theme.HelixStatus
import com.onyxlens.helix.ui.theme.HelixTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

private data class StopReasonRow(
    val state: TerminalConnectionState,
    val problem: TerminalProblem?,
    val button: String?,
    val buttonEnabled: Boolean,
    val shellKeyEnabled: Boolean,
    val locked: Boolean,
)

private val STOP_REASON_ROWS = listOf(
    StopReasonRow(TerminalConnectionState.Connected, null, null, false, true, false),
    StopReasonRow(TerminalConnectionState.Connecting, null, null, false, false, false),
    StopReasonRow(TerminalConnectionState.Reconnecting, TerminalProblem.LOST, "Reconnect", true, false, false),
    StopReasonRow(
        TerminalConnectionState.Reconnecting, TerminalProblem.SIGNING_IN, "Sign in again", false, false, true,
    ),
    StopReasonRow(TerminalConnectionState.DataExpired, null, "Sign in again", true, false, true),
    StopReasonRow(
        TerminalConnectionState.DataExpired, TerminalProblem.SIGN_IN_FAILED, "Sign in again", true, false, true,
    ),
    StopReasonRow(TerminalConnectionState.Disconnected, TerminalProblem.ENDED, "Reconnect", true, false, false),
    StopReasonRow(TerminalConnectionState.Disconnected, TerminalProblem.SHELL_GONE, "Reconnect", true, false, false),
    StopReasonRow(TerminalConnectionState.Disconnected, TerminalProblem.TAKEN_OVER, "Reconnect", true, false, false),
    StopReasonRow(TerminalConnectionState.Error, TerminalProblem.REFUSED, "Reconnect", true, false, false),
    StopReasonRow(TerminalConnectionState.Error, TerminalProblem.PASSWORD_WANTED, "Reconnect", true, false, false),
    StopReasonRow(TerminalConnectionState.Error, TerminalProblem.PASSPHRASE_WANTED, "Reconnect", true, false, false),
    StopReasonRow(TerminalConnectionState.Error, TerminalProblem.CODE_WANTED, "Reconnect", true, false, false),
    StopReasonRow(
        TerminalConnectionState.Error, TerminalProblem.LOGIN_METHOD_REFUSED, "Reconnect", true, false, false,
    ),
    StopReasonRow(TerminalConnectionState.Error, TerminalProblem.NO_ANSWER, "Reconnect", true, false, false),
    StopReasonRow(TerminalConnectionState.Error, TerminalProblem.TERMIX_STEP_WANTED, "Reconnect", true, false, false),
    StopReasonRow(TerminalConnectionState.Error, TerminalProblem.NO_CONNECTION, "Reconnect", true, false, false),
)

/** Full matrix over TerminalConnectionState and TerminalProblem, buttons, and unsent text. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h800dp")
class TerminalStatesTableTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val transport = PlayedTransport()
    private val repo = FakeWorkspaceTreeRepository()
    private lateinit var viewModel: TerminalViewModel
    private lateinit var tabId: String

    @After
    fun tearDown() = scope.cancel()

    private fun tab(
        state: TerminalConnectionState,
        problem: TerminalProblem? = null,
        message: String? = null,
        attempt: Int = 0,
    ) = TerminalTabState(
        id = "t",
        title = "core",
        target = TerminalTarget.SshHost(hostId = 1L, hostName = "core"),
        state = state,
        errorMessage = message,
        problem = problem,
        attempt = attempt,
    )

    private fun open(state: TerminalConnectionState, problem: TerminalProblem? = null) {
        viewModel = TerminalViewModel(transport, repo, TerminalBufferRegistry(scope))
        composeRule.setContent { HelixTheme { TerminalScreen(viewModel) } }
        tabId = viewModel.openHostSshTab(TermixHost(id = 1L, name = "core", ip = "192.0.2.10"))
        composeRule.waitForIdle()
        transport.says(tabId, state, problem)
        composeRule.waitForIdle()
    }

    @Test
    fun everyStateAndProblem_producesExpectedNoticeShape() {
        val problems = listOf<TerminalProblem?>(null) + TerminalProblem.entries
        for (state in TerminalConnectionState.entries) {
            for (problem in problems) {
                val n = terminalNotice(tab(state, problem, message = "msg", attempt = 1), slow = false, unsent = false)
                val withUnsent = terminalNotice(
                    tab(state, problem, message = "msg", attempt = 1),
                    slow = false,
                    unsent = true,
                )
                when (state) {
                    TerminalConnectionState.Connected -> {
                        assertNull("$state/$problem", n)
                        assertNull("$state/$problem unsent", withUnsent)
                    }
                    TerminalConnectionState.Connecting -> {
                        assertEquals("$state/$problem", "Connecting to core", n?.title)
                        assertNull("$state/$problem", n?.action)
                        assertFalse("$state/$problem", n?.locked == true)
                        assertEquals("What you wrote is still here.", withUnsent?.detail)
                    }
                    TerminalConnectionState.Reconnecting -> {
                        val expectedAction = if (problem == TerminalProblem.SIGNING_IN) {
                            TerminalAction.SIGN_IN
                        } else {
                            TerminalAction.RECONNECT
                        }
                        assertEquals("$state/$problem", expectedAction, n?.action)
                        assertEquals("$state/$problem", problem == TerminalProblem.SIGNING_IN, n?.locked == true)
                        assertEquals("$state/$problem", problem == TerminalProblem.SIGNING_IN, n?.busy == true)
                        assertTrue("$state/$problem", withUnsent?.detail?.contains("What you wrote") == true)
                    }
                    TerminalConnectionState.DataExpired -> {
                        assertEquals("$state/$problem", TerminalAction.SIGN_IN, n?.action)
                        assertTrue("$state/$problem", n?.locked == true)
                        assertFalse("$state/$problem", n?.busy == true)
                        assertTrue("$state/$problem", withUnsent?.detail?.contains("What you wrote") == true)
                    }
                    TerminalConnectionState.Error, TerminalConnectionState.Disconnected -> {
                        assertEquals("$state/$problem", TerminalAction.RECONNECT, n?.action)
                        assertFalse("$state/$problem", n?.locked == true)
                        assertTrue("$state/$problem", withUnsent?.detail?.contains("What you wrote") == true)
                    }
                }
            }
        }
    }

    @Test
    fun reconnectingWithZeroAttempt_omitsCount() {
        val n = terminalNotice(
            tab(TerminalConnectionState.Reconnecting, TerminalProblem.LOST, attempt = 0),
            slow = false,
            unsent = false,
        )
        assertEquals("Trying again.", n?.detail)
    }

    @Test
    fun statusDotColors_matchEveryConnectionState() {
        val expected = mapOf(
            TerminalConnectionState.Connected to HelixStatus.Healthy,
            TerminalConnectionState.Connecting to HelixStatus.Warning,
            TerminalConnectionState.Reconnecting to HelixStatus.Warning,
            TerminalConnectionState.DataExpired to HelixStatus.Error,
            TerminalConnectionState.Error to HelixStatus.Error,
            TerminalConnectionState.Disconnected to HelixStatus.Unknown,
        )
        assertEquals(expected, TerminalConnectionState.entries.associateWith { it.toHelixStatus() })
    }

    private fun assertStopReasonRow(row: StopReasonRow) {
        transport.says(tabId, row.state, row.problem)
        composeRule.waitForIdle()
        if (row.button != null) {
            val btn = composeRule.onNodeWithText(row.button).assertIsDisplayed()
            if (row.buttonEnabled) btn.assertIsEnabled() else btn.assertIsNotEnabled()
        } else {
            composeRule.onNodeWithText("Reconnect").assertDoesNotExist()
            composeRule.onNodeWithText("Sign in again").assertDoesNotExist()
        }
        if (row.locked) {
            composeRule.onNodeWithText("tmux").assertDoesNotExist()
            composeRule.onNodeWithText("Write").assertDoesNotExist()
        } else {
            val tmuxKey = composeRule.onNodeWithText("tmux").assertIsDisplayed()
            if (row.shellKeyEnabled) tmuxKey.assertIsEnabled() else tmuxKey.assertIsNotEnabled()
            composeRule.onNodeWithText("Write").assertIsDisplayed().assertIsEnabled()
            composeRule.onNodeWithText("Copy").assertIsDisplayed().assertIsEnabled()
            composeRule.onNodeWithText("Paste").assertIsDisplayed().assertIsEnabled()
            composeRule.onNodeWithText("Tab").assertDoesNotExist()
            composeRule.onNodeWithText("More").assertDoesNotExist()
        }
    }

    @Test
    fun screenButtons_matchStateForEveryStopReason() {
        open(TerminalConnectionState.Connected)
        STOP_REASON_ROWS.forEach(::assertStopReasonRow)

        transport.says(tabId, TerminalConnectionState.Disconnected, TerminalProblem.TAKEN_OVER)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Reconnect").performClick()
        assertEquals(listOf(tabId), transport.reconnected)

        transport.says(tabId, TerminalConnectionState.DataExpired, TerminalProblem.SIGN_IN_FAILED)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Sign in again").performClick()
        assertEquals(1, transport.signIns)
    }

    @Test
    fun closingWriteFieldWithDraft_doesNotWarnAboutUnsentTextOnDrop() {
        open(TerminalConnectionState.Connected)
        composeRule.onNodeWithText("Write").performClick()
        composeRule.onNodeWithContentDescription("Command").performClick()
        viewModel.drafts.write(tabId, "uname -a")
        composeRule.onNodeWithText("Write").performClick()
        transport.says(tabId, TerminalConnectionState.Reconnecting, TerminalProblem.LOST)
        composeRule.waitForIdle()
        assertEquals("uname -a", viewModel.drafts.textOf(tabId))
        composeRule.onNode(hasText("What you wrote is still here", substring = true)).assertDoesNotExist()
    }

    @Test
    fun pasteWhileDisconnected_shouldNotClaimPastedToShell() {
        val cb = RuntimeEnvironment.getApplication()
            .getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cb.setPrimaryClip(ClipData.newPlainText("test", "echo hi"))
        open(TerminalConnectionState.Disconnected, TerminalProblem.ENDED)
        composeRule.onNodeWithText("Paste").performClick()
        composeRule.waitForIdle()
        assertEquals("echo hi", viewModel.drafts.textOf(tabId))
        assertTrue(transport.sent.isEmpty())
        composeRule.onNodeWithText("Pasted").assertDoesNotExist()
        composeRule.onNodeWithText("Kept in Write").assertIsDisplayed()
    }

    @Test
    fun pasteWhenConnectedSendFails_keepsTextInWriteAndSaysSo() {
        val cb = RuntimeEnvironment.getApplication()
            .getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cb.setPrimaryClip(ClipData.newPlainText("test", "echo hi"))
        transport.taking = false
        open(TerminalConnectionState.Connected)
        composeRule.onNodeWithText("Paste").performClick()
        composeRule.waitForIdle()
        assertEquals("echo hi", viewModel.drafts.textOf(tabId))
        assertTrue(viewModel.drafts.fieldOpen)
        composeRule.onNodeWithText("Pasted").assertDoesNotExist()
        composeRule.onNodeWithText("Kept in Write").assertIsDisplayed()
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun failedSendAfterCloseTab_shouldNotReopenFieldOrKeepOrphanDraft() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val localTransport = PlayedTransport().apply { taking = false }
            val localRepo = FakeWorkspaceTreeRepository()
            val vm = TerminalViewModel(localTransport, localRepo, TerminalBufferRegistry(CoroutineScope(dispatcher)))
            val t1 = vm.openHostSshTab(TermixHost(id = 1L, name = "core"))
            val t2 = vm.openHostSshTab(TermixHost(id = 2L, name = "nas"))
            advanceUntilIdle()
            localTransport.says(t1, TerminalConnectionState.Connected)
            advanceUntilIdle()
            vm.selectTab(t1)
            vm.drafts.write(t1, "ls")
            vm.drafts.fieldOpen = false
            vm.sendDraft()
            vm.closeTab(t1)
            advanceUntilIdle()
            assertEquals(t2, vm.uiState.value.activeTabId)
            assertEquals("", vm.drafts.textOf(t1))
            assertFalse(vm.drafts.fieldOpen)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun failedInputOrPasteAfterCloseTab_dropsTextAndLeavesWriteClosed() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val localTransport = PlayedTransport().apply { taking = false }
            val localRepo = FakeWorkspaceTreeRepository()
            val vm = TerminalViewModel(localTransport, localRepo, TerminalBufferRegistry(CoroutineScope(dispatcher)))
            val t1 = vm.openHostSshTab(TermixHost(id = 1L, name = "core"))
            val t2 = vm.openHostSshTab(TermixHost(id = 2L, name = "nas"))
            advanceUntilIdle()
            localTransport.says(t1, TerminalConnectionState.Connected)
            advanceUntilIdle()
            vm.selectTab(t1)
            vm.drafts.fieldOpen = false
            vm.sendInput("whoami")
            vm.pasteText("uptime")
            vm.closeTab(t1)
            advanceUntilIdle()
            assertEquals(t2, vm.uiState.value.activeTabId)
            assertEquals("", vm.drafts.textOf(t1))
            assertFalse(vm.drafts.fieldOpen)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun failedSendAfterSwitchingTabs_keepsDraftOnOriginalTabWithoutOpeningWriteOnNewTab() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val localTransport = PlayedTransport().apply { taking = false }
            val localRepo = FakeWorkspaceTreeRepository()
            val vm = TerminalViewModel(localTransport, localRepo, TerminalBufferRegistry(CoroutineScope(dispatcher)))
            val t1 = vm.openHostSshTab(TermixHost(id = 1L, name = "core"))
            val t2 = vm.openHostSshTab(TermixHost(id = 2L, name = "nas"))
            advanceUntilIdle()
            localTransport.says(t1, TerminalConnectionState.Connected)
            localTransport.says(t2, TerminalConnectionState.Connected)
            advanceUntilIdle()
            vm.selectTab(t1)
            vm.drafts.write(t1, "ls")
            vm.drafts.fieldOpen = false
            vm.sendDraft()
            vm.selectTab(t2)
            advanceUntilIdle()
            assertEquals("ls", vm.drafts.textOf(t1))
            assertEquals("", vm.drafts.textOf(t2))
            assertFalse(vm.drafts.fieldOpen)

            vm.selectTab(t1)
            assertTrue("the text is in sight again", vm.drafts.fieldOpen)
            vm.selectTab(t2)
            vm.drafts.fieldOpen = false
            vm.closeTab(t2)
            assertTrue("also when its tab comes to the front by itself", vm.drafts.fieldOpen)
        } finally {
            Dispatchers.resetMain()
        }
    }
}
