package com.onyxlens.helix.ui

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
import com.onyxlens.helix.core.model.TerminalTarget
import com.onyxlens.helix.core.model.TermixApiException
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.terminal.TerminalEvent
import com.onyxlens.helix.core.terminal.TerminalTransport
import com.onyxlens.helix.ui.state.SpecialTerminalKey
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.ActionPhase
import com.onyxlens.helix.ui.state.EditorStatus
import com.onyxlens.helix.ui.state.WorkspacePage
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.state.dockerEmptyStateMessage
import com.onyxlens.helix.terminal.TerminalBufferRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FakeTerminalTransport : TerminalTransport {
    val _events = MutableSharedFlow<TerminalEvent>()
    override val events: Flow<TerminalEvent> = _events

    var lastConnectedConfig: TerminalSessionConfig? = null
    var lastSentInput: Pair<String, String>? = null
    var lastResized: Triple<String, Int, Int>? = null
    var disconnectedTabId: String? = null

    override suspend fun connect(config: TerminalSessionConfig) {
        lastConnectedConfig = config
        _events.emit(TerminalEvent.StateChanged(config.tabId, TerminalConnectionState.Connected))
    }

    override suspend fun sendInput(tabId: String, data: String) {
        lastSentInput = Pair(tabId, data)
    }

    override suspend fun resize(tabId: String, cols: Int, rows: Int) {
        lastResized = Triple(tabId, cols, rows)
    }

    override suspend fun attachTmux(tabId: String, session: String) {
        lastSentInput = Pair(tabId, "tmux attach -t $session\r")
    }

    override suspend fun detachTmux(tabId: String) {
        lastSentInput = Pair(tabId, "\u0002d")
    }

    var disconnectAllCalls = 0

    override suspend fun disconnectAll() {
        disconnectAllCalls++
    }

    override suspend fun disconnect(tabId: String) {
        disconnectedTabId = tabId
        _events.emit(TerminalEvent.StateChanged(tabId, TerminalConnectionState.Disconnected))
    }
}

class FakeWorkspaceTreeRepository : WorkspaceTreeRepository {
    val _dockerSessionsByHost = MutableStateFlow<Map<Long, DockerSshSession>>(emptyMap())
    override val dockerSessionsByHost: StateFlow<Map<Long, DockerSshSession>> = _dockerSessionsByHost.asStateFlow()

    val _stacksByHost = MutableStateFlow<Map<Long, List<DockerStack>>>(emptyMap())
    override val stacksByHost: StateFlow<Map<Long, List<DockerStack>>> = _stacksByHost.asStateFlow()

    val _containersByHost = MutableStateFlow<Map<Long, List<DockerContainer>>>(emptyMap())
    override val containersByHost: StateFlow<Map<Long, List<DockerContainer>>> = _containersByHost.asStateFlow()

    val _containerLogs = MutableStateFlow<Map<String, DockerLogsResult>>(emptyMap())
    override val containerLogs: StateFlow<Map<String, DockerLogsResult>> = _containerLogs.asStateFlow()

    val _sftpSessionsByHost = MutableStateFlow<Map<Long, SftpSession>>(emptyMap())
    override val sftpSessionsByHost: StateFlow<Map<Long, SftpSession>> = _sftpSessionsByHost.asStateFlow()

    val _sftpCurrentPathByHost = MutableStateFlow<Map<Long, String>>(emptyMap())
    override val sftpCurrentPathByHost: StateFlow<Map<Long, String>> = _sftpCurrentPathByHost.asStateFlow()

    val _sftpEntriesByHost = MutableStateFlow<Map<Long, List<SftpEntry>>>(emptyMap())
    override val sftpEntriesByHost: StateFlow<Map<Long, List<SftpEntry>>> = _sftpEntriesByHost.asStateFlow()

    val _openFileContent = MutableStateFlow<SftpFileContent?>(null)
    override val openFileContent: StateFlow<SftpFileContent?> = _openFileContent.asStateFlow()

    val _terminalTabs = MutableStateFlow<List<TerminalTabState>>(emptyList())
    override val terminalTabs: StateFlow<List<TerminalTabState>> = _terminalTabs.asStateFlow()

    val _activeTerminalTabId = MutableStateFlow<String?>(null)
    override val activeTerminalTabId: StateFlow<String?> = _activeTerminalTabId.asStateFlow()

    val _isLoading = MutableStateFlow(false)
    override val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    val _lastError = MutableStateFlow<TermixApiException?>(null)
    override val lastError: StateFlow<TermixApiException?> = _lastError.asStateFlow()

    var lastContainerAction: Triple<Long, String, DockerContainerAction>? = null
    var lastWrittenFile: Triple<Long, String, String>? = null

    /** Hosts whose calls fail; like the real repository, a failure is also left in [lastError]. */
    var failures: Map<Long, TermixApiException> = emptyMap()

    private fun <T> reply(hostId: Long, value: T): Result<T> {
        val failure = failures[hostId]
        _lastError.value = failure
        return if (failure == null) Result.success(value) else Result.failure(failure)
    }

    var refreshFailure: TermixApiException? = null

    /** False lets the Docker half of a load succeed, so only its file listing fails. */
    var dockerLoadFails = true

    val dockerLoads = mutableListOf<Long>()

    override suspend fun openHost(hostId: Long): Result<Unit> {
        val session = DockerSshSession(sessionId = "sess_$hostId", hostId = hostId)
        _dockerSessionsByHost.value = _dockerSessionsByHost.value + (hostId to session)
        dockerLoads += hostId
        beforeReply(hostId)
        refreshFailure?.let {
            _lastError.value = it
            return Result.failure(it)
        }
        return if (dockerLoadFails) reply(hostId, Unit) else Result.success(Unit)
    }

    override suspend fun performContainerAction(hostId: Long, containerId: String, action: DockerContainerAction): Result<DockerActionResult> {
        lastContainerAction = Triple(hostId, containerId, action)
        beforeReply(hostId)
        return reply(hostId, DockerActionResult(success = true))
    }

    /** Runs inside the calls for one host's data, so a test can hold the reply back. */
    var beforeReply: suspend (hostId: Long) -> Unit = {}

    override suspend fun fetchContainerLogs(hostId: Long, containerId: String, tail: Int): Result<DockerLogsResult> {
        beforeReply(hostId)
        val result = DockerLogsResult(containerId = containerId, logs = "Container log sample line\n")
        return reply(hostId, result)
    }

    override suspend fun performStackAction(hostId: Long, stackName: String, action: DockerStackAction): Result<DockerActionResult> {
        stackActions += Triple(hostId, stackName, action)
        beforeReply(hostId)
        return reply(hostId, DockerActionResult(success = true))
    }

    val stackActions = mutableListOf<Triple<Long, String, DockerStackAction>>()
    var savedCompose: Triple<Long, String, String>? = null
    var fileIsTruncated = false

    /** What the next opened file is; null is a short text. */
    var file: SftpFileContent? = null
    var compose: DockerComposeFile? = null

    override suspend fun getStackCompose(hostId: Long, stackName: String): Result<DockerComposeFile> {
        beforeReply(hostId)
        val text = "services:\n  app:\n    image: nginx"
        return reply(hostId, compose ?: DockerComposeFile(stackName = stackName, content = text))
    }

    override suspend fun updateStackCompose(hostId: Long, stackName: String, content: String): Result<DockerComposeFile> {
        savedCompose = Triple(hostId, stackName, content)
        return reply(hostId, DockerComposeFile(stackName = stackName, content = content))
    }

    /** Folders that cannot be opened. */
    var lockedFolders: Set<String> = emptySet()
    var beforeListing: suspend (path: String) -> Unit = {}

    override suspend fun browseSftpDirectory(hostId: Long, path: String): Result<List<SftpEntry>> {
        beforeReply(hostId)
        beforeListing(path)
        val locked = TermixApiException.HttpError(httpStatus = 403, message = "permission denied")
            .takeIf { path in lockedFolders }
        (locked ?: failures[hostId])?.let { return Result.failure(it) }
        val entries = listOf(SftpEntry(name = "test.txt", path = "$path/test.txt", isDirectory = false, sizeBytes = 1024))
        _sftpEntriesByHost.value = _sftpEntriesByHost.value + (hostId to entries)
        _sftpCurrentPathByHost.value = _sftpCurrentPathByHost.value + (hostId to path)
        return Result.success(entries)
    }

    override suspend fun readSftpFile(hostId: Long, path: String): Result<SftpFileContent> {
        beforeReply(hostId)
        if (hostId in failures) return reply(hostId, SftpFileContent(path = path, content = ""))
        val content = file
            ?: SftpFileContent(path = path, content = "Hello Helix SFTP", isTruncated = fileIsTruncated)
        _openFileContent.value = content
        return Result.success(content)
    }

    override suspend fun writeSftpFile(hostId: Long, path: String, content: String): Result<SftpTransferResult> {
        lastWrittenFile = Triple(hostId, path, content)
        beforeReply(hostId)
        return reply(hostId, SftpTransferResult(success = true, sourcePath = path, targetPath = path))
    }

    override suspend fun transferSftpFileToHost(sourceHostId: Long, sourcePath: String, targetHostId: Long, targetPath: String): Result<SftpTransferResult> {
        return Result.success(SftpTransferResult(success = true))
    }

    override fun upsertTerminalTab(tab: TerminalTabState) {
        val updated = _terminalTabs.value.filterNot { it.id == tab.id } + tab
        _terminalTabs.value = updated
    }

    override fun selectTerminalTab(tabId: String) {
        _activeTerminalTabId.value = tabId
    }

    override fun closeTerminalTab(tabId: String) {
        _terminalTabs.value = _terminalTabs.value.filterNot { it.id == tabId }
    }

    private val _workspaceClears = MutableStateFlow(0)
    override val workspaceClears: StateFlow<Int> = _workspaceClears.asStateFlow()

    override fun clearWorkspace() {
        _dockerSessionsByHost.value = emptyMap()
        _stacksByHost.value = emptyMap()
        _containersByHost.value = emptyMap()
        _sftpEntriesByHost.value = emptyMap()
        _openFileContent.value = null
        _terminalTabs.value = emptyList()
        _activeTerminalTabId.value = null
        _workspaceClears.value += 1
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class Phase2ViewModelsTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var transport: FakeTerminalTransport
    private lateinit var workspaceRepo: FakeWorkspaceTreeRepository
    private lateinit var terminalViewModel: TerminalViewModel
    private lateinit var workspaceViewModel: WorkspaceViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        transport = FakeTerminalTransport()
        workspaceRepo = FakeWorkspaceTreeRepository()
        // Own registry on the test dispatcher: the shared one publishes on Dispatchers.Default after a delay and
        // would resume the view model on the real Main dispatcher once this test has reset it (leaked-coroutine flake).
        terminalViewModel = TerminalViewModel(transport, workspaceRepo, TerminalBufferRegistry(CoroutineScope(testDispatcher)))
        workspaceViewModel = WorkspaceViewModel(workspaceRepo)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun terminalViewModel_openHostSshTab_connectsAndSelects() = runTest(testDispatcher) {
        val host = TermixHost(id = 1L, name = "core", ip = "192.0.2.100")
        terminalViewModel.openHostSshTab(host)
        advanceUntilIdle()

        val activeTab = terminalViewModel.uiState.value.activeTab
        assertNotNull(activeTab)
        assertEquals("core", activeTab?.title)
        assertNotNull(transport.lastConnectedConfig)
        assertEquals(host.id, (transport.lastConnectedConfig?.target as? TerminalTarget.SshHost)?.hostId)
    }

    @Test
    fun terminalViewModel_sendsSpecialKeysCorrectly() = runTest(testDispatcher) {
        val host = TermixHost(id = 2L, name = "desktop", ip = "192.0.2.101")
        terminalViewModel.openHostSshTab(host)
        advanceUntilIdle()

        val tabId = terminalViewModel.uiState.value.activeTabId!!
        terminalViewModel.sendSpecialKey(SpecialTerminalKey.ESC)
        advanceUntilIdle()

        assertEquals(Pair(tabId, "\u001B"), transport.lastSentInput)

        terminalViewModel.sendSpecialKey(SpecialTerminalKey.ENTER)
        advanceUntilIdle()

        assertEquals(Pair(tabId, "\r"), transport.lastSentInput)
    }

    @Test
    fun workspaceViewModel_selectHost_surfacesDockerRefreshFailure() = runTest(testDispatcher) {
        workspaceRepo.refreshFailure = TermixApiException.HttpError(
            httpStatus = 403,
            message = "Docker is not enabled for this host in Termix Host Settings",
        )

        workspaceViewModel.selectHost(1L)
        advanceUntilIdle()

        assertEquals(
            "Docker is not enabled for this host in Termix Host Settings",
            workspaceViewModel.uiState.value.errorMessage,
        )
    }

    @Test
    fun dockerEmptyStateMessage_showsErrorInsteadOfNoContainers() {
        assertEquals(
            "No Docker stacks or containers found for this host.",
            dockerEmptyStateMessage(null),
        )
        assertEquals(
            "Could not load Docker containers: boom",
            dockerEmptyStateMessage("boom"),
        )
    }

    @Test
    fun workspaceViewModel_selectHost_loadsWorkspaceAndSftp() = runTest(testDispatcher) {
        workspaceViewModel.selectHost(1L)
        advanceUntilIdle()

        assertEquals(1L, workspaceViewModel.uiState.value.selectedHostId)
        assertEquals("/", workspaceViewModel.uiState.value.sftpCurrentPath)
        assertEquals(1, workspaceViewModel.uiState.value.sftpEntries.size)
        assertEquals("test.txt", workspaceViewModel.uiState.value.sftpEntries[0].name)
    }

    @Test
    fun workspaceViewModel_performContainerAction_triggersRepo() = runTest(testDispatcher) {
        workspaceViewModel.selectHost(1L)
        advanceUntilIdle()

        workspaceViewModel.performContainerAction("c_123", DockerContainerAction.RESTART)
        advanceUntilIdle()

        assertEquals(Triple(1L, "c_123", DockerContainerAction.RESTART), workspaceRepo.lastContainerAction)
    }

    @Test
    fun workspaceViewModel_openFile_opensAnEditor() = runTest(testDispatcher) {
        workspaceViewModel.selectHost(1L)
        advanceUntilIdle()

        val entry = SftpEntry(name = "test.txt", path = "/test.txt")
        workspaceViewModel.openFile(entry)
        advanceUntilIdle()

        val page = workspaceViewModel.uiState.value.page as? WorkspacePage.Editor
        assertEquals("Hello Helix SFTP", page?.savedText)
        assertEquals("Hello Helix SFTP", page?.draft)
    }

    @Test
    fun workspaceViewModel_selectHost_showsOnlyThatHostsStacksAndContainers() = runTest(testDispatcher) {
        workspaceRepo._containersByHost.value = mapOf(
            1L to listOf(DockerContainer(id = "a", name = "on-core", hostId = 1L)),
            2L to listOf(DockerContainer(id = "b", name = "on-nas", hostId = 2L)),
        )
        workspaceRepo._stacksByHost.value = mapOf(
            1L to listOf(DockerStack(name = "core-stack")),
            2L to listOf(DockerStack(name = "nas-stack")),
        )
        advanceUntilIdle()

        // Host 3 has no Docker data. Coming back to a host must bring its own lists back.
        val expected = listOf(
            1L to ("on-core" to "core-stack"),
            2L to ("on-nas" to "nas-stack"),
            1L to ("on-core" to "core-stack"),
            3L to null,
            1L to ("on-core" to "core-stack"),
        )
        for ((hostId, names) in expected) {
            workspaceViewModel.selectHost(hostId)
            // Before and after the reload: the lists change together with the host.
            repeat(2) {
                val state = workspaceViewModel.uiState.value
                assertEquals(hostId, state.selectedHostId)
                assertEquals(listOfNotNull(names?.first), state.containers.map { it.name })
                assertEquals(listOfNotNull(names?.second), state.stacks.map { it.name })
                advanceUntilIdle()
            }
        }
    }

    @Test
    fun workspaceViewModel_selectHost_showsOnlyThatHostsFiles() = runTest(testDispatcher) {
        workspaceViewModel.selectHost(1L)
        advanceUntilIdle()
        workspaceViewModel.browseDirectory("/srv")
        advanceUntilIdle()
        assertEquals("/srv", workspaceViewModel.uiState.value.sftpCurrentPath)

        workspaceViewModel.selectHost(2L)
        assertEquals("/", workspaceViewModel.uiState.value.sftpCurrentPath)
        assertTrue(workspaceViewModel.uiState.value.sftpEntries.isEmpty())
    }

    @Test
    fun workspaceViewModel_logsThatArriveAfterAHostChange_areNotShown() = runTest(testDispatcher) {
        workspaceViewModel.selectHost(1L)
        advanceUntilIdle()
        val reply = CompletableDeferred<Unit>()
        workspaceRepo.beforeReply = { reply.await() }
        workspaceViewModel.viewContainerLogs(DockerContainer(id = "a", name = "on-core", hostId = 1L))
        advanceUntilIdle()

        workspaceViewModel.selectHost(2L)
        reply.complete(Unit)
        advanceUntilIdle()

        assertNull(workspaceViewModel.uiState.value.page)
    }

    @Test
    fun workspaceViewModel_fileThatArrivesAfterAHostChange_isNotOpened() = runTest(testDispatcher) {
        workspaceViewModel.selectHost(1L)
        advanceUntilIdle()
        val reply = CompletableDeferred<Unit>()
        workspaceRepo.beforeReply = { reply.await() }
        workspaceViewModel.openFile(SftpEntry(name = "test.txt", path = "/test.txt"))
        advanceUntilIdle()

        workspaceViewModel.selectHost(2L)
        reply.complete(Unit)
        advanceUntilIdle()

        assertNull(workspaceViewModel.uiState.value.page)
    }

    @Test
    fun workspaceViewModel_saveFile_writesToTheHostTheFileWasOpenedFrom() = runTest(testDispatcher) {
        workspaceViewModel.selectHost(1L)
        advanceUntilIdle()
        workspaceViewModel.openFile(SftpEntry(name = "test.txt", path = "/test.txt"))
        advanceUntilIdle()

        workspaceViewModel.pages.edit("edited")
        workspaceViewModel.selectHost(2L)
        advanceUntilIdle()
        workspaceViewModel.pages.save()
        advanceUntilIdle()

        assertEquals(Triple(1L, "/test.txt", "edited"), workspaceRepo.lastWrittenFile)
    }

    private val coreFailed = TermixApiException.HttpError(httpStatus = 500, message = "core failed")

    /** What a person looking at the selected host is told went wrong: the lists, the folder, a row or an open page. */
    private fun shownFailure(): String? {
        val state = workspaceViewModel.uiState.value
        return state.errorMessage
            ?: state.filesError
            ?: state.actions.entries.firstOrNull { (key, action) ->
                key.hostId == state.selectedHostId && action.phase == ActionPhase.FAILED
            }?.value?.reason
            ?: (state.page as? WorkspacePage.Logs)?.error
            ?: ((state.page as? WorkspacePage.Editor)?.status as? EditorStatus.Failed)?.message
    }

    /** Every call that can fail for the selected host. Save is separate: it has its own message. */
    private val hostCalls: Map<String, (WorkspaceViewModel) -> Unit> = mapOf(
        "load" to { it.selectHost(1L) },
        "file part of a load" to {
            workspaceRepo.dockerLoadFails = false
            it.selectHost(1L)
        },
        "container action" to { it.performContainerAction("a", DockerContainerAction.STOP) },
        "stack action" to { it.performStackAction("core-stack", DockerStackAction.DOWN) },
        "logs" to { it.viewContainerLogs(DockerContainer(id = "a", name = "on-core", hostId = 1L)) },
        "browse" to { it.browseDirectory("/srv") },
        "open file" to { it.openFile(SftpEntry(name = "test.txt", path = "/test.txt")) },
    )

    @Test
    fun workspaceViewModel_failureThatArrivesAfterAHostChange_isNotShownUnderTheNewHost() = runTest(testDispatcher) {
        val shown = hostCalls.mapValues { (_, call) ->
            workspaceRepo.failures = emptyMap()
            workspaceRepo.dockerLoadFails = true
            workspaceRepo.beforeReply = {}
            workspaceViewModel.selectHost(1L)
            advanceUntilIdle()
            val reply = CompletableDeferred<Unit>()
            workspaceRepo.beforeReply = { hostId -> if (hostId == 1L) reply.await() }
            workspaceRepo.failures = mapOf(1L to coreFailed)
            call(workspaceViewModel)
            advanceUntilIdle()

            workspaceViewModel.selectHost(2L)
            advanceUntilIdle()
            reply.complete(Unit)
            advanceUntilIdle()
            assertEquals(2L, workspaceViewModel.uiState.value.selectedHostId)
            shownFailure()
        }

        assertEquals(hostCalls.mapValues { null }, shown)
    }

    @Test
    fun workspaceViewModel_failureOfTheSelectedHost_isShown() = runTest(testDispatcher) {
        val shown = hostCalls.mapValues { (_, call) ->
            workspaceRepo.failures = emptyMap()
            workspaceRepo.dockerLoadFails = true
            workspaceViewModel.pages.discard()
            workspaceViewModel.selectHost(1L)
            workspaceViewModel.refresh()
            advanceUntilIdle()
            assertNull(shownFailure())
            workspaceRepo.failures = mapOf(1L to coreFailed)
            call(workspaceViewModel)
            advanceUntilIdle()
            shownFailure()
        }

        assertEquals(hostCalls.mapValues { "core failed" }, shown)
    }

    @Test
    fun workspaceViewModel_failedSave_isReportedAfterAHostChange_butNotAsTheNewHostsError() = runTest(testDispatcher) {
        workspaceViewModel.selectHost(1L)
        advanceUntilIdle()
        workspaceViewModel.openFile(SftpEntry(name = "test.txt", path = "/test.txt"))
        advanceUntilIdle()
        workspaceViewModel.pages.edit("edited")
        val reply = CompletableDeferred<Unit>()
        workspaceRepo.beforeReply = { reply.await() }
        workspaceRepo.failures = mapOf(1L to TermixApiException.HttpError(httpStatus = 500, message = "disk full"))
        workspaceViewModel.pages.save()
        advanceUntilIdle()

        workspaceViewModel.selectHost(2L)
        reply.complete(Unit)
        advanceUntilIdle()

        assertNull(workspaceViewModel.uiState.value.errorMessage)
        val page = workspaceViewModel.uiState.value.page as WorkspacePage.Editor
        assertEquals(EditorStatus.Failed("Not saved. disk full"), page.status)
        assertEquals("the text is still there to save again", "edited", page.draft)
    }
}
