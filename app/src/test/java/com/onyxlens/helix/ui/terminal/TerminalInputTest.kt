package com.onyxlens.helix.ui.terminal

import android.view.KeyEvent as AndroidKeyEvent
import com.onyxlens.helix.core.api.WorkspaceTreeRepository
import com.onyxlens.helix.core.model.DockerActionResult
import com.onyxlens.helix.core.model.DockerComposeFile
import com.onyxlens.helix.core.model.DockerContainer
import com.onyxlens.helix.core.model.DockerContainerAction
import com.onyxlens.helix.core.model.DockerLogsResult
import com.onyxlens.helix.core.model.DockerSshSession
import com.onyxlens.helix.core.model.DockerStack
import com.onyxlens.helix.core.model.DockerStackAction
import com.onyxlens.helix.core.model.SftpEntry
import com.onyxlens.helix.core.model.SftpFileContent
import com.onyxlens.helix.core.model.SftpSession
import com.onyxlens.helix.core.model.SftpTransferResult
import com.onyxlens.helix.core.model.TerminalConnectionState
import com.onyxlens.helix.core.model.TerminalSessionConfig
import com.onyxlens.helix.core.model.TerminalTabState
import com.onyxlens.helix.core.model.TermixApiException
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.terminal.TerminalEvent
import com.onyxlens.helix.core.terminal.TerminalTransport
import com.onyxlens.helix.terminal.TerminalBufferRegistry
import com.onyxlens.helix.ui.state.SpecialTerminalKey
import com.onyxlens.helix.ui.state.TerminalViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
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

@OptIn(ExperimentalCoroutinesApi::class)
class TerminalInputTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var transport: RecordingTerminalTransport
    private lateinit var workspaceRepo: InMemoryWorkspaceRepo
    private lateinit var registry: TerminalBufferRegistry
    private lateinit var viewModel: TerminalViewModel
    private lateinit var imeController: TerminalImeInputController
    private lateinit var tabId: String

    @Before
    fun setUp() = runTest(testDispatcher) {
        Dispatchers.setMain(testDispatcher)
        transport = RecordingTerminalTransport()
        workspaceRepo = InMemoryWorkspaceRepo()
        registry = TerminalBufferRegistry(CoroutineScope(testDispatcher))
        viewModel = TerminalViewModel(transport, workspaceRepo, registry)
        imeController = TerminalImeInputController(
            onSendText = { viewModel.sendInput(it) },
            onSendRaw = { viewModel.sendRawInput(it) },
        )
        tabId = viewModel.openHostSshTab(TermixHost(id = 1L, name = "host", ip = "192.0.2.10"))
        advanceUntilIdle()
        transport.sentInputs.clear()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun imeTypedTextEnterAndBackspace_sendExpectedBytesToTransport() = runTest(testDispatcher) {
        imeController.commitText("ls -la")
        imeController.commitText("\n")
        imeController.deleteSurroundingText(beforeLength = 1, afterLength = 0)
        imeController.performEditorAction()
        assertTrue(
            imeController.handleKeyCode(
                action = AndroidKeyEvent.ACTION_DOWN,
                keyCode = AndroidKeyEvent.KEYCODE_DEL,
                unicodeChar = 0,
                ctrlPressed = false,
                altPressed = false,
                shiftPressed = false,
            ),
        )
        assertTrue(
            imeController.handleKeyCode(
                action = AndroidKeyEvent.ACTION_DOWN,
                keyCode = AndroidKeyEvent.KEYCODE_ENTER,
                unicodeChar = 0,
                ctrlPressed = false,
                altPressed = false,
                shiftPressed = false,
            ),
        )
        advanceUntilIdle()

        assertEquals(
            listOf(
                tabId to "ls -la",
                tabId to "\r",
                tabId to "\u007F",
                tabId to "\r",
                tabId to "\u007F",
                tabId to "\r",
            ),
            transport.sentInputs,
        )
    }

    @Test
    fun imeComposingTextAndCorrections_emitMinimalBackspaceAndTextDiffs() = runTest(testDispatcher) {
        imeController.setComposingText("l")
        imeController.setComposingText("ls")
        imeController.setComposingText("lt")
        imeController.commitText("ls ")
        imeController.setComposingText("pwd")
        imeController.finishComposingText()
        advanceUntilIdle()

        assertEquals(
            listOf(
                tabId to "l",
                tabId to "s",
                tabId to "\u007F",
                tabId to "t",
                tabId to "\u007F",
                tabId to "s ",
                tabId to "pwd",
            ),
            transport.sentInputs,
        )
    }

    @Test
    fun imeControlAndNavigationKeys_sendExpectedVt100Sequences() = runTest(testDispatcher) {
        val cases = listOf(
            KeyInputCase(AndroidKeyEvent.KEYCODE_TAB, expected = "\t"),
            KeyInputCase(AndroidKeyEvent.KEYCODE_ESCAPE, expected = "\u001B"),
            KeyInputCase(AndroidKeyEvent.KEYCODE_DPAD_UP, expected = "\u001B[A"),
            KeyInputCase(AndroidKeyEvent.KEYCODE_DPAD_DOWN, expected = "\u001B[B"),
            KeyInputCase(AndroidKeyEvent.KEYCODE_DPAD_LEFT, expected = "\u001B[D"),
            KeyInputCase(AndroidKeyEvent.KEYCODE_DPAD_RIGHT, expected = "\u001B[C"),
            KeyInputCase(AndroidKeyEvent.KEYCODE_C, ctrlPressed = true, expected = "\u0003"),
            KeyInputCase(AndroidKeyEvent.KEYCODE_D, ctrlPressed = true, expected = "\u0004"),
            KeyInputCase(AndroidKeyEvent.KEYCODE_Z, ctrlPressed = true, expected = "\u001A"),
            KeyInputCase(AndroidKeyEvent.KEYCODE_L, ctrlPressed = true, expected = "\u000C"),
            KeyInputCase(AndroidKeyEvent.KEYCODE_X, altPressed = true, expected = "\u001Bx"),
        )
        cases.forEach { k ->
            val downHandled = imeController.handleKeyCode(
                action = AndroidKeyEvent.ACTION_DOWN,
                keyCode = k.keyCode,
                unicodeChar = 0,
                ctrlPressed = k.ctrlPressed,
                altPressed = k.altPressed,
                shiftPressed = false,
            )
            val upHandled = imeController.handleKeyCode(
                action = AndroidKeyEvent.ACTION_UP,
                keyCode = k.keyCode,
                unicodeChar = 0,
                ctrlPressed = k.ctrlPressed,
                altPressed = k.altPressed,
                shiftPressed = false,
            )
            assertTrue(downHandled)
            assertTrue(upHandled)
        }
        assertFalse(
            imeController.handleKeyCode(
                action = AndroidKeyEvent.ACTION_DOWN,
                keyCode = AndroidKeyEvent.KEYCODE_CTRL_LEFT,
                unicodeChar = 0,
                ctrlPressed = true,
                altPressed = false,
                shiftPressed = false,
            ),
        )
        advanceUntilIdle()

        assertEquals(cases.map { tabId to it.expected }, transport.sentInputs)
    }

    @Test
    fun stickyModifierBarCtrlAndAlt_modifySoftKeyboardTextAndReset() = runTest(testDispatcher) {
        viewModel.sendSpecialKey(SpecialTerminalKey.TOGGLE_CTRL)
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.isCtrlActive)

        imeController.commitText("c")
        advanceUntilIdle()
        assertFalse(viewModel.uiState.value.isCtrlActive)

        viewModel.sendSpecialKey(SpecialTerminalKey.TOGGLE_ALT)
        advanceUntilIdle()
        imeController.commitText("f")
        advanceUntilIdle()
        assertFalse(viewModel.uiState.value.isAltActive)

        viewModel.sendSpecialKey(SpecialTerminalKey.TOGGLE_CTRL)
        advanceUntilIdle()
        imeController.commitText("ab")
        advanceUntilIdle()

        assertEquals(
            listOf(
                tabId to "\u0003",
                tabId to "\u001Bf",
                tabId to "\u0001b",
            ),
            transport.sentInputs,
        )
    }

    @Test
    fun pasteText_usesBracketedPasteOnlyWhenDec2004Enabled() = runTest(testDispatcher) {
        viewModel.pasteText("echo hi\npwd")
        advanceUntilIdle()

        transport.eventsFlow.emit(TerminalEvent.Output(tabId, "\u001B[?2004h$ "))
        advanceTimeBy(TerminalBufferRegistry.PUBLISH_INTERVAL_MS + 10)
        advanceUntilIdle()
        viewModel.pasteText("echo hi\npwd")
        advanceUntilIdle()

        transport.eventsFlow.emit(TerminalEvent.Output(tabId, "\u001B[?2004l"))
        advanceTimeBy(TerminalBufferRegistry.PUBLISH_INTERVAL_MS + 10)
        advanceUntilIdle()
        viewModel.pasteText("ls")
        advanceUntilIdle()

        assertEquals(
            listOf(
                tabId to "echo hi\npwd",
                tabId to "\u001B[200~echo hi\npwd\u001B[201~",
                tabId to "ls",
            ),
            transport.sentInputs,
        )
    }

    private data class KeyInputCase(
        val keyCode: Int,
        val ctrlPressed: Boolean = false,
        val altPressed: Boolean = false,
        val expected: String,
    )

    private class RecordingTerminalTransport : TerminalTransport {
        val eventsFlow = MutableSharedFlow<TerminalEvent>()
        override val events: Flow<TerminalEvent> = eventsFlow
        val sentInputs = mutableListOf<Pair<String, String>>()

        override suspend fun connect(config: TerminalSessionConfig) {
            eventsFlow.emit(TerminalEvent.StateChanged(config.tabId, TerminalConnectionState.Connected))
        }

        override suspend fun sendInput(tabId: String, data: String) {
            sentInputs.add(tabId to data)
        }

        override suspend fun resize(tabId: String, cols: Int, rows: Int) = Unit
        override suspend fun attachTmux(tabId: String, session: String) = Unit
        override suspend fun detachTmux(tabId: String) = Unit
        override suspend fun disconnect(tabId: String) = Unit
    }

    private class InMemoryWorkspaceRepo : WorkspaceTreeRepository {
        private val _terminalTabs = MutableStateFlow<List<TerminalTabState>>(emptyList())
        private val _activeTerminalTabId = MutableStateFlow<String?>(null)

        override val dockerSessionsByHost: StateFlow<Map<Long, DockerSshSession>> = MutableStateFlow(emptyMap())
        override val stacksByHost: StateFlow<Map<Long, List<DockerStack>>> = MutableStateFlow(emptyMap())
        override val containersByHost: StateFlow<Map<Long, List<DockerContainer>>> = MutableStateFlow(emptyMap())
        override val containerLogs: StateFlow<Map<String, DockerLogsResult>> = MutableStateFlow(emptyMap())
        override val sftpSessionsByHost: StateFlow<Map<Long, SftpSession>> = MutableStateFlow(emptyMap())
        override val sftpCurrentPathByHost: StateFlow<Map<Long, String>> = MutableStateFlow(emptyMap())
        override val sftpEntriesByHost: StateFlow<Map<Long, List<SftpEntry>>> = MutableStateFlow(emptyMap())
        override val openFileContent: StateFlow<SftpFileContent?> = MutableStateFlow(null)
        override val terminalTabs: StateFlow<List<TerminalTabState>> = _terminalTabs.asStateFlow()
        override val activeTerminalTabId: StateFlow<String?> = _activeTerminalTabId.asStateFlow()
        override val isLoading: StateFlow<Boolean> = MutableStateFlow(false)
        override val lastError: StateFlow<TermixApiException?> = MutableStateFlow(null)

        override suspend fun connectHostWorkspace(hostId: Long): Result<DockerSshSession> =
            Result.failure(UnsupportedOperationException())

        override suspend fun refreshDockerTree(hostId: Long): Result<Unit> = Result.success(Unit)

        override suspend fun performContainerAction(
            hostId: Long,
            containerId: String,
            action: DockerContainerAction,
        ): Result<DockerActionResult> = Result.failure(UnsupportedOperationException())

        override suspend fun fetchContainerLogs(
            hostId: Long,
            containerId: String,
            tail: Int,
        ): Result<DockerLogsResult> = Result.failure(UnsupportedOperationException())

        override suspend fun performStackAction(
            hostId: Long,
            stackName: String,
            action: DockerStackAction,
        ): Result<DockerActionResult> = Result.failure(UnsupportedOperationException())

        override suspend fun getStackCompose(hostId: Long, stackName: String): Result<DockerComposeFile> =
            Result.failure(UnsupportedOperationException())

        override suspend fun updateStackCompose(
            hostId: Long,
            stackName: String,
            content: String,
        ): Result<DockerComposeFile> = Result.failure(UnsupportedOperationException())

        override suspend fun browseSftpDirectory(hostId: Long, path: String): Result<List<SftpEntry>> =
            Result.success(emptyList())

        override suspend fun readSftpFile(hostId: Long, path: String): Result<SftpFileContent> =
            Result.failure(UnsupportedOperationException())

        override suspend fun writeSftpFile(hostId: Long, path: String, content: String): Result<SftpTransferResult> =
            Result.failure(UnsupportedOperationException())

        override suspend fun transferSftpFileToHost(
            sourceHostId: Long,
            sourcePath: String,
            targetHostId: Long,
            targetPath: String,
        ): Result<SftpTransferResult> = Result.failure(UnsupportedOperationException())

        override fun upsertTerminalTab(tab: TerminalTabState) {
            _terminalTabs.value = _terminalTabs.value.filterNot { it.id == tab.id } + tab
            _activeTerminalTabId.value = tab.id
        }

        override fun selectTerminalTab(tabId: String) {
            _activeTerminalTabId.value = tabId
        }

        override fun closeTerminalTab(tabId: String) {
            _terminalTabs.value = _terminalTabs.value.filterNot { it.id == tabId }
        }

        override val workspaceClears: StateFlow<Int> = MutableStateFlow(0)

        override fun clearWorkspace() {
            _terminalTabs.value = emptyList()
            _activeTerminalTabId.value = null
        }
    }
}
