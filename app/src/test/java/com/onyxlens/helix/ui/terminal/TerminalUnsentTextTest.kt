package com.onyxlens.helix.ui.terminal

import com.onyxlens.helix.core.model.TerminalConnectionState
import com.onyxlens.helix.core.model.TerminalProblem
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.terminal.TerminalBufferRegistry
import com.onyxlens.helix.ui.FakeWorkspaceTreeRepository
import com.onyxlens.helix.ui.state.SpecialTerminalKey
import com.onyxlens.helix.ui.state.TerminalViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private const val DELETE = "\u007F"

/** Text reaches a shell or stays with the user. It is never dropped without a word, and never sent unasked. */
@OptIn(ExperimentalCoroutinesApi::class)
class TerminalUnsentTextTest {

    private val dispatcher = StandardTestDispatcher()
    private val transport = PlayedTransport()
    private val repo = FakeWorkspaceTreeRepository()
    private lateinit var viewModel: TerminalViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        viewModel = newViewModel()
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun newViewModel() =
        TerminalViewModel(transport, repo, TerminalBufferRegistry(CoroutineScope(dispatcher)))

    private fun TestScope.open(name: String = "core"): String {
        val tabId = viewModel.openHostSshTab(TermixHost(id = 1L, name = name, ip = "192.0.2.10"))
        advanceUntilIdle()
        return tabId
    }

    private fun TestScope.say(
        tabId: String,
        state: TerminalConnectionState,
        problem: TerminalProblem? = null,
        message: String? = null,
    ) {
        transport.says(tabId, state, problem, message)
        advanceUntilIdle()
    }

    @Test
    fun textWrittenWhileLost_staysInTheField_andIsNotSentWhenTheConnectionReturns() = runTest(dispatcher) {
        val tab = open()
        say(tab, TerminalConnectionState.Reconnecting, TerminalProblem.LOST)
        viewModel.drafts.write(tab, "docker ps")
        viewModel.sendDraft()
        advanceUntilIdle()
        assertEquals("docker ps", viewModel.drafts.textOf(tab))

        say(tab, TerminalConnectionState.Connected)
        assertEquals("docker ps", viewModel.drafts.textOf(tab))
        assertTrue(transport.sent.isEmpty())

        viewModel.sendDraft()
        viewModel.sendDraft()
        advanceUntilIdle()
        assertEquals("a second press sends nothing", listOf(tab to "docker ps\r"), transport.sent)
        assertEquals("", viewModel.drafts.textOf(tab))
    }

    @Test
    fun textThatTheConnectionDoesNotTake_goesBackToTheField() = runTest(dispatcher) {
        val tab = open()
        say(tab, TerminalConnectionState.Connected)
        transport.taking = false
        viewModel.drafts.write(tab, "ls")
        viewModel.sendDraft()
        viewModel.sendInput("x")
        advanceUntilIdle()
        assertEquals("lsx", viewModel.drafts.textOf(tab))
        assertTrue(viewModel.drafts.fieldOpen)
    }

    @Test
    fun keysTypedWithoutAShell_becomeTextInTheField() = runTest(dispatcher) {
        val tab = open()
        viewModel.sendRawInput("\r")
        assertEquals("an Enter with nothing before it", "", viewModel.drafts.textOf(tab))
        viewModel.sendInput("l")
        viewModel.sendInput("st")
        viewModel.sendRawInput(DELETE)
        viewModel.sendRawInput("\u001B[A")
        viewModel.sendSpecialKey(SpecialTerminalKey.CTRL_C)
        viewModel.pasteText(" -la")
        advanceUntilIdle()
        assertEquals("ls -la", viewModel.drafts.textOf(tab))
        assertTrue(viewModel.drafts.fieldOpen)
        assertTrue(transport.sent.isEmpty())
    }

    /** Each way in which a line can end: the box of the screen, a keyboard, a paste. */
    @Test
    fun linesTypedWithoutAShell_stayApart_andAreSentOnlyWhenAsked() = runTest(dispatcher) {
        val tab = open()
        say(tab, TerminalConnectionState.Disconnected, TerminalProblem.ENDED)
        viewModel.sendInput("cd /tmp\r")
        viewModel.sendInput("ls")
        viewModel.sendRawInput("\r")
        viewModel.pasteText("pwd\r\n")
        viewModel.pasteText("id\r")
        advanceUntilIdle()
        val lines = listOf("cd /tmp", "ls", "pwd", "id").joinToString("\n")
        assertEquals(lines + "\n", viewModel.drafts.textOf(tab))

        say(tab, TerminalConnectionState.Connected)
        assertTrue(transport.sent.isEmpty())
        viewModel.sendDraft()
        advanceUntilIdle()
        assertEquals("one Enter at the end", listOf(tab to lines + "\r"), transport.sent)
    }

    @Test
    fun oneLineWithItsEnter_isSentAsOneLine() = runTest(dispatcher) {
        val tab = open()
        viewModel.sendInput("ls\r")
        say(tab, TerminalConnectionState.Connected)
        viewModel.sendDraft()
        advanceUntilIdle()
        assertEquals(listOf(tab to "ls\r"), transport.sent)
    }

    @Test
    fun aLineTheConnectionDoesNotTake_keepsItsEnter() = runTest(dispatcher) {
        val tab = open()
        say(tab, TerminalConnectionState.Connected)
        transport.taking = false
        viewModel.sendInput("cd /tmp\r")
        viewModel.sendInput("ls\r")
        advanceUntilIdle()
        assertEquals("cd /tmp\nls\n", viewModel.drafts.textOf(tab))
    }

    @Test
    fun reconnect_isForTheTabInFront_andSigningInIsForAll() = runTest(dispatcher) {
        val first = open("core")
        val second = open("nas")
        viewModel.reconnect()
        viewModel.selectTab(first)
        viewModel.reconnect()
        advanceUntilIdle()
        assertEquals(listOf(second, first), transport.reconnected)
        assertEquals(0, transport.signIns)

        viewModel.signInAgain()
        advanceUntilIdle()
        assertEquals(1, transport.signIns)
        assertEquals(2, transport.reconnected.size)
    }

    @Test
    fun withoutATab_reconnectDoesNothing() = runTest(dispatcher) {
        viewModel.reconnect()
        advanceUntilIdle()
        assertTrue(transport.reconnected.isEmpty())
    }

    @Test
    fun severalLines_areSentAsOnePaste() = runTest(dispatcher) {
        val tab = open()
        say(tab, TerminalConnectionState.Connected)
        transport.prints(tab, "\u001B[?2004h$ ")
        advanceUntilIdle()
        viewModel.drafts.write(tab, "a\nb")
        viewModel.sendDraft()
        advanceUntilIdle()
        assertEquals(listOf(tab to "\u001B[200~a\nb\u001B[201~\r"), transport.sent)
    }

    @Test
    fun eachTabKeepsItsOwnText_andAClosedTabTakesItAlong() = runTest(dispatcher) {
        val first = open("core")
        viewModel.sendInput("one")
        val second = open("nas")
        viewModel.sendInput("two")
        advanceUntilIdle()
        assertEquals("one", viewModel.drafts.textOf(first))
        assertEquals("two", viewModel.drafts.textOf(second))

        viewModel.closeTab(second)
        advanceUntilIdle()
        assertEquals("", viewModel.drafts.textOf(second))
        assertEquals("one", viewModel.drafts.textOf(first))
    }

    @Test
    fun openingASecondTab_doesNotForgetWhatIsKnownOfTheFirst() = runTest(dispatcher) {
        val first = open("core")
        say(first, TerminalConnectionState.Error, TerminalProblem.REFUSED, "Wrong key")
        open("nas")
        val tab = viewModel.uiState.value.tabs.first { it.id == first }
        assertEquals(TerminalConnectionState.Error, tab.state)
        assertEquals(TerminalProblem.REFUSED, tab.problem)
        assertEquals("Wrong key", tab.errorMessage)
    }

    @Test
    fun aWindowThatOpensLater_knowsTheStateOfTheTabs() = runTest(dispatcher) {
        val tab = open()
        say(tab, TerminalConnectionState.DataExpired)
        val later = newViewModel()
        advanceUntilIdle()
        assertEquals(TerminalConnectionState.DataExpired, later.uiState.value.activeTab?.state)
    }

    @Test
    fun aTabClosedInAnotherWindow_doesNotSwallowWhatIsTyped() = runTest(dispatcher) {
        val first = open("core")
        val second = open("nas")
        say(first, TerminalConnectionState.Connected)
        repo.closeTerminalTab(second)
        advanceUntilIdle()
        viewModel.sendInput("ls")
        advanceUntilIdle()
        assertEquals(listOf(first to "ls"), transport.sent)
    }

    /** The keyboard on the glasses sends its Enter as a special key, and its letters as text. */
    @Test
    fun everyKindOfEnter_startsTheNextLine() = runTest(dispatcher) {
        val enters = listOf<() -> Unit>(
            { viewModel.sendInput("\r") },
            { viewModel.sendRawInput("\r") },
            { viewModel.sendSpecialKey(SpecialTerminalKey.ENTER) },
        )
        val tab = open()
        for (taking in listOf(true, false)) {
            transport.taking = taking
            say(tab, if (taking) TerminalConnectionState.Reconnecting else TerminalConnectionState.Connected)
            for (enter in enters) {
                viewModel.drafts.write(tab, "")
                viewModel.sendInput("cd build")
                enter()
                viewModel.sendInput("ls")
                advanceUntilIdle()
                assertEquals("cd build\nls", viewModel.drafts.textOf(tab))
            }
        }
        assertTrue(transport.sent.isEmpty())
    }

    @Test
    fun ctrlAndAlt_doNotOutliveAKeyThatNoShellTook() = runTest(dispatcher) {
        val keys = listOf<() -> Unit>(
            { viewModel.sendInput("c") },
            { viewModel.sendSpecialKey(SpecialTerminalKey.UP) },
        )
        val tab = open()
        for (modifier in listOf(SpecialTerminalKey.TOGGLE_CTRL, SpecialTerminalKey.TOGGLE_ALT)) {
            for (key in keys) {
                say(tab, TerminalConnectionState.Reconnecting, TerminalProblem.LOST)
                viewModel.sendSpecialKey(modifier)
                key()
                advanceUntilIdle()
                assertEquals("no text for a command", "", viewModel.drafts.textOf(tab))

                say(tab, TerminalConnectionState.Connected)
                viewModel.sendInput("d")
                advanceUntilIdle()
                assertEquals("$modifier", listOf(tab to "d"), transport.sent.toList())
                transport.sent.clear()
            }
        }
    }

    @Test
    fun ctrl_neverChangesAWholeLine() = runTest(dispatcher) {
        val tab = open()
        say(tab, TerminalConnectionState.Connected)
        viewModel.drafts.write(tab, "date")
        viewModel.sendSpecialKey(SpecialTerminalKey.TOGGLE_CTRL)
        viewModel.sendDraft()
        viewModel.sendInput("x")
        advanceUntilIdle()
        assertEquals(listOf(tab to "date\r", tab to "x"), transport.sent.toList())
    }

    @Test
    fun theKeysOfMore_sendTheirSequences_andTmuxAttaches() = runTest(dispatcher) {
        val tab = open()
        say(tab, TerminalConnectionState.Connected)
        val keys = listOf(
            SpecialTerminalKey.HOME,
            SpecialTerminalKey.END,
            SpecialTerminalKey.PAGE_UP,
            SpecialTerminalKey.PAGE_DOWN,
            SpecialTerminalKey.TMUX_ATTACH,
        )
        keys.forEach(viewModel::sendSpecialKey)
        advanceUntilIdle()
        assertEquals(listOf("\u001B[H", "\u001B[F", "\u001B[5~", "\u001B[6~"), transport.sent.map { it.second })
        assertEquals(listOf("helix"), transport.tmux)
    }

    @Test
    fun signOut_dropsTheText() = runTest(dispatcher) {
        val tab = open()
        viewModel.sendInput("secret")
        repo.clearWorkspace()
        advanceUntilIdle()
        assertEquals("", viewModel.drafts.textOf(tab))
        assertFalse(viewModel.uiState.value.tabs.any())
    }
}
