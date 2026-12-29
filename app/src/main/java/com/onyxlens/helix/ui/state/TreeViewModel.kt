package com.onyxlens.helix.ui.state

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.onyxlens.helix.core.api.WorkspaceTreeRepository
import com.onyxlens.helix.core.model.DockerContainer
import com.onyxlens.helix.core.model.DockerContainerAction
import com.onyxlens.helix.core.model.DockerStack
import com.onyxlens.helix.core.model.DockerStackAction
import com.onyxlens.helix.core.model.SftpEntry
import com.onyxlens.helix.core.model.TextLock
import com.onyxlens.helix.core.model.editable
import com.onyxlens.helix.core.model.TerminalTabState
import com.onyxlens.helix.ui.tree.ContentTab
import com.onyxlens.helix.ui.tree.TabKind
import com.onyxlens.helix.ui.tree.TabsState
import com.onyxlens.helix.ui.tree.mergeMessage
import com.onyxlens.helix.ui.tree.streamSubject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LogsState(
    val text: String = "",
    val isLoading: Boolean = false,
    val error: String? = null,
)

data class FileEdit(
    val hostId: Long,
    val path: String,
    val name: String,
    val content: String,
    /** Why this is not the whole file as it is on the host, or null. */
    val lock: TextLock? = null,
)

/** Where the main Tree window draws its one stream surface. */
@Immutable
sealed interface StreamSurface {
    /** The stream is drawn inside its own stream tab. */
    data object InTab : StreamSurface

    /** XR Full Space: the stream is in its own spatial panel; [tabId] owns that surface. */
    data class FullSpacePanel(val tabId: String?, val subject: String? = null) : StreamSurface

    /** Home Space/desktop: the stream is in its own detached window; [tabId] owns it. */
    data class DetachedWindow(
        val windowId: Long,
        val tabId: String?,
        val subject: String? = null,
    ) : StreamSurface
}

/** True when [tabId] is the stream tab that owns the non-tab surface, so only that tab shows the popped state. */
fun StreamSurface.ownsStreamTab(tabId: String): Boolean = when (this) {
    StreamSurface.InTab -> false
    is StreamSurface.FullSpacePanel -> this.tabId == tabId
    is StreamSurface.DetachedWindow -> this.tabId == tabId
}

/** The open stream tab that owns this non-tab surface, when it is still open. */
fun StreamSurface.ownerTabId(): String? = when (this) {
    StreamSurface.InTab -> null
    is StreamSurface.FullSpacePanel -> tabId
    is StreamSurface.DetachedWindow -> tabId
}

/** The PC name of the stream on this surface, kept even after its tab closes. */
fun StreamSurface.ownerSubject(): String? = when (this) {
    StreamSurface.InTab -> null
    is StreamSurface.FullSpacePanel -> subject
    is StreamSurface.DetachedWindow -> subject
}

/** Gives a stream tab ownership when none is set or the old owner tab is no longer open. */
private fun StreamSurface.adoptStreamTab(tabId: String, subject: String, tabs: TabsState): StreamSurface = when (this) {
    StreamSurface.InTab -> this
    is StreamSurface.FullSpacePanel -> if (this.tabId == null || tabs.tabs.none { it.id == this.tabId }) {
        copy(tabId = tabId, subject = subject)
    } else {
        this
    }
    is StreamSurface.DetachedWindow -> if (this.tabId == null || tabs.tabs.none { it.id == this.tabId }) {
        copy(tabId = tabId, subject = subject)
    } else {
        this
    }
}

@Immutable
data class TreeUiState(
    val expanded: Set<String> = emptySet(),
    val stacksByHost: Map<Long, List<DockerStack>> = emptyMap(),
    val containersByHost: Map<Long, List<DockerContainer>> = emptyMap(),
    val loadingHosts: Set<Long> = emptySet(),
    val tabs: TabsState = TabsState(),
    val logsByTab: Map<String, LogsState> = emptyMap(),
    val sftpPathByHost: Map<Long, String> = emptyMap(),
    val sftpEntriesByHost: Map<Long, List<SftpEntry>> = emptyMap(),
    val fileEdit: FileEdit? = null,
    /** The one coordinated stream surface; Full Space panel and Home detached window cannot both be on. */
    val streamSurface: StreamSurface = StreamSurface.InTab,
    val treeVisible: Boolean = true,
    val tabsVisible: Boolean = true,
    val message: String? = null,
    val hostFilter: String = "",
    /**
     * True until Tree has shown a tab since the layout last switched to it. Kept here and not in the composition,
     * because the trackpad deck takes Tree off the screen.
     */
    val streamFocusPending: Boolean = true,
) {
    /** True when the stream is in its own Full Space spatial panel. */
    val streamPoppedOut: Boolean get() = streamSurface is StreamSurface.FullSpacePanel

    /** True when the stream is in its own Home Space/desktop detached window. */
    val streamDetached: Boolean get() = streamSurface is StreamSurface.DetachedWindow

    /** The id of the open detached stream window, when it is detached. */
    val detachedStreamWindowId: Long? get() = (streamSurface as? StreamSurface.DetachedWindow)?.windowId
}

/**
 * Allocates detached stream window ids from a durable high-water mark that survives process death. Every restored
 * attach also raises the persisted mark, so a fresh process cannot allocate an id below a restored window's id.
 */
internal class DetachedWindowIdAllocator(
    private val store: DetachedWindowIdStore = InMemoryDetachedWindowIdStore(),
) {
    private var expectedId: Long? = null

    /** Allocates a fresh id above the persisted mark, raising the mark before returning it. */
    @Synchronized
    fun newId(): Long {
        val id = store.readHighWaterMark() + 1
        store.writeHighWaterMark(id)
        return id
    }

    /** Records the id of the window the main window launches next. */
    @Synchronized
    fun expect(windowId: Long) {
        expectedId = windowId
    }

    /**
     * Claims the expected launch id, a fresh one without it, or the saved id after recreation. A saved id raises the
     * persisted mark past it; one matching the pending expectation clears that expectation so the next launch gets
     * a fresh id instead of a duplicate.
     */
    @Synchronized
    fun attach(savedWindowId: Long? = null): Long {
        if (savedWindowId != null) {
            raiseHighWaterMarkTo(savedWindowId)
            if (expectedId == savedWindowId) expectedId = null
            return savedWindowId
        }
        val id = expectedId
        expectedId = null
        return id ?: newId()
    }

    private fun raiseHighWaterMarkTo(id: Long) {
        if (id > store.readHighWaterMark()) store.writeHighWaterMark(id)
    }
}

/**
 * Bridges the main Tree window and the Home Space detached stream window, which is a separate Activity in the
 * same process. The main window allocates a fresh window id for each detached stream window; close requests
 * carry that id and the detached window answers them through its own settings guard. A close report carries the
 * id too, so a late report from an older window never clears a newer detached state. Ids and close-request
 * sequences share one durable high-water mark, so both stay past everything earlier processes saved.
 */
object DetachedStreamWindow {
    /** A detached window has actually finished. */
    data class Closed(val windowId: Long)

    /** Ask window [windowId] to close through its settings guard; [sequence] lets repeated asks fire again. */
    data class CloseRequest(val windowId: Long, val sequence: Long)

    private val _closed = MutableStateFlow(Closed(0L))
    val closed: StateFlow<Closed> = _closed.asStateFlow()

    private val _closeRequests = MutableStateFlow(CloseRequest(0L, 0L))
    val closeRequests: StateFlow<CloseRequest> = _closeRequests.asStateFlow()

    private var windowIds = DetachedWindowIdAllocator()

    /**
     * Installs the durable store and starts with empty in-memory state. Called once from `HelixApp.onCreate` and
     * again by tests that model a fresh process over the same persisted store.
     */
    @Synchronized
    internal fun installStore(store: DetachedWindowIdStore) {
        windowIds = DetachedWindowIdAllocator(store)
        _closed.value = Closed(0L)
        _closeRequests.value = CloseRequest(0L, 0L)
    }

    /** Allocates a fresh id for one detached stream window. */
    fun newWindowId(): Long = windowIds.newId()

    /** The main window records the id of the window it launches next. */
    fun expect(windowId: Long) = windowIds.expect(windowId)

    /** The detached stream Activity claims the id its launch expected, or a fresh one when it has no saved id. */
    fun attach(savedWindowId: Long? = null): Long = windowIds.attach(savedWindowId)

    /** Asks the detached window [windowId] to close through its settings guard. */
    @Synchronized
    fun requestClose(windowId: Long) {
        _closeRequests.value = CloseRequest(windowId, windowIds.newId())
    }

    /** The detached window reports that it has actually finished. */
    fun closed(windowId: Long) {
        _closed.value = Closed(windowId)
    }
}

/**
 * State for the concept-A cockpit: expanded tree nodes, per-host Docker/SFTP data (straight from
 * [WorkspaceTreeRepository]) and the open content tabs.
 */
@Stable
class TreeViewModel(
    private val workspaceRepo: WorkspaceTreeRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(TreeUiState())
    val uiState: StateFlow<TreeUiState> = _uiState.asStateFlow()

    /** Terminal ids ever seen in the terminal ViewModel; only those may be dropped by [syncTerminalTabs]. */
    private var seenTerminalIds: Set<String> = emptySet()

    init {
        viewModelScope.launch {
            workspaceRepo.stacksByHost.collect { map -> _uiState.update { it.copy(stacksByHost = map) } }
        }
        viewModelScope.launch {
            workspaceRepo.containersByHost.collect { map -> _uiState.update { it.copy(containersByHost = map) } }
        }
        viewModelScope.launch {
            workspaceRepo.sftpEntriesByHost.collect { map -> _uiState.update { it.copy(sftpEntriesByHost = map) } }
        }
        viewModelScope.launch {
            workspaceRepo.sftpCurrentPathByHost.collect { map -> _uiState.update { it.copy(sftpPathByHost = map) } }
        }
        viewModelScope.launch {
            // Tabs, logs and the file editor are this model's own copies; only the window arrangement stays.
            workspaceRepo.workspaceClears.drop(1).collect {
                seenTerminalIds = emptySet()
                _uiState.update { TreeUiState(treeVisible = it.treeVisible, tabsVisible = it.tabsVisible) }
            }
        }
        viewModelScope.launch {
            workspaceRepo.lastError.collect { error ->
                // Per-action messages wrap this same error; mergeMessage keeps only one of them.
                userFacingErrorMessage(error)?.let { postMessage(it) }
            }
        }
        viewModelScope.launch {
            DetachedStreamWindow.closed.collect { closed ->
                _uiState.update { state ->
                    val surface = state.streamSurface
                    if (surface is StreamSurface.DetachedWindow && surface.windowId == closed.windowId) {
                        state.copy(streamSurface = StreamSurface.InTab)
                    } else {
                        state
                    }
                }
            }
        }
    }

    // --- tree -------------------------------------------------------------------------------

    fun toggleExpanded(key: String) {
        _uiState.update {
            it.copy(expanded = if (key in it.expanded) it.expanded - key else it.expanded + key)
        }
    }

    /** Expands a host node and loads its Docker tree on first expansion. */
    fun expandHost(key: String, hostId: Long) {
        val state = _uiState.value
        val wasExpanded = key in state.expanded
        toggleExpanded(key)
        if (!wasExpanded && state.stacksByHost[hostId] == null && state.containersByHost[hostId] == null) {
            loadHost(hostId)
        }
    }

    fun loadHost(hostId: Long) {
        viewModelScope.launch {
            _uiState.update { it.copy(loadingHosts = it.loadingHosts + hostId) }
            workspaceRepo.openHost(hostId)
                .onFailure { e -> postMessage("Docker refresh failed: ${e.message}") }
            _uiState.update { it.copy(loadingHosts = it.loadingHosts - hostId) }
        }
    }

    fun containerAction(hostId: Long, containerId: String, action: DockerContainerAction) {
        viewModelScope.launch {
            _uiState.update { it.copy(loadingHosts = it.loadingHosts + hostId) }
            workspaceRepo.performContainerAction(hostId, containerId, action)
                .onFailure { e -> postMessage("${action.wireName} failed: ${e.message}") }
            _uiState.update { it.copy(loadingHosts = it.loadingHosts - hostId) }
        }
    }

    fun stackAction(hostId: Long, stackName: String, action: DockerStackAction) {
        viewModelScope.launch {
            _uiState.update { it.copy(loadingHosts = it.loadingHosts + hostId) }
            workspaceRepo.performStackAction(hostId, stackName, action)
                .onFailure { e -> postMessage("${action.wireName} $stackName failed: ${e.message}") }
            _uiState.update { it.copy(loadingHosts = it.loadingHosts - hostId) }
        }
    }

    // --- tabs -------------------------------------------------------------------------------

    fun openTab(tab: ContentTab) {
        _uiState.update { state ->
            val tabs = state.tabs.open(tab)
            val surface = if (tab.kind == TabKind.STREAM) {
                state.streamSurface.adoptStreamTab(tab.id, tab.streamSubject(), tabs)
            } else {
                state.streamSurface
            }
            state.copy(tabs = tabs, streamSurface = surface)
        }
    }

    /** Mirrors the terminal ViewModel's tab list into the tree tabs (see [syncTerminalTabs]). */
    fun syncTerminalTabs(terminals: List<TerminalTabState>) {
        _uiState.update {
            val (tabs, seen) = com.onyxlens.helix.ui.tree.syncTerminalTabs(it.tabs, terminals, seenTerminalIds)
            seenTerminalIds = seen
            if (tabs == it.tabs) it else it.copy(tabs = tabs)
        }
    }

    fun selectTab(id: String) {
        _uiState.update { it.copy(tabs = it.tabs.select(id)) }
    }

    fun closeTab(id: String) {
        val surface = _uiState.value.streamSurface
        val owned = surface.ownsStreamTab(id)
        _uiState.update {
            it.copy(tabs = it.tabs.close(id), logsByTab = it.logsByTab - id)
        }
        if (owned) {
            when (surface) {
                StreamSurface.InTab -> Unit
                is StreamSurface.FullSpacePanel -> dockStream()
                is StreamSurface.DetachedWindow -> DetachedStreamWindow.requestClose(surface.windowId)
            }
        }
    }

    // --- logs -------------------------------------------------------------------------------

    fun refreshLogs(tabId: String, hostId: Long, containerId: String) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(logsByTab = it.logsByTab + (tabId to (it.logsByTab[tabId] ?: LogsState()).copy(isLoading = true, error = null)))
            }
            val result = workspaceRepo.fetchContainerLogs(hostId, containerId, tail = 300)
            _uiState.update {
                val next = result.fold(
                    onSuccess = { LogsState(text = it.combinedText) },
                    onFailure = { e -> LogsState(error = userFacingErrorMessage(e) ?: "Failed to load logs") },
                )
                it.copy(logsByTab = it.logsByTab + (tabId to next))
            }
        }
    }

    // --- files ------------------------------------------------------------------------------

    fun browse(hostId: Long, path: String) {
        viewModelScope.launch {
            workspaceRepo.browseSftpDirectory(hostId, path)
                .onFailure { e -> postMessage("SFTP: ${e.message}") }
        }
    }

    fun openFile(hostId: Long, entry: SftpEntry) {
        viewModelScope.launch {
            workspaceRepo.readSftpFile(hostId, entry.path).fold(
                onSuccess = { content ->
                    val file = content.editable()
                    _uiState.update {
                        it.copy(fileEdit = FileEdit(hostId, entry.path, entry.name, file.text, file.lock))
                    }
                },
                onFailure = { e -> postMessage("Open ${entry.name} failed: ${e.message}") },
            )
        }
    }

    fun dismissFile() {
        _uiState.update { it.copy(fileEdit = null) }
    }

    // --- misc -------------------------------------------------------------------------------

    fun setStreamFocusPending(pending: Boolean) {
        _uiState.update { it.copy(streamFocusPending = pending) }
    }

    /** Opens the stream in its own Home Space detached window [windowId], owned by [tabId]. */
    fun detachStream(windowId: Long, tabId: String?, subject: String? = null) {
        _uiState.update { state ->
            if (state.streamSurface is StreamSurface.DetachedWindow) {
                state
            } else {
                state.copy(streamSurface = StreamSurface.DetachedWindow(windowId, tabId, subject))
            }
        }
    }

    /** Pops the stream out into its own XR Full Space panel, owned by [tabId]. */
    fun popOutStream(tabId: String?, subject: String? = null) {
        _uiState.update { state ->
            if (state.streamSurface is StreamSurface.DetachedWindow) {
                state
            } else {
                state.copy(streamSurface = StreamSurface.FullSpacePanel(tabId, subject))
            }
        }
    }

    /** Docks the stream back into its tab, closing the Full Space panel or clearing a finished detached state. */
    fun dockStream() {
        _uiState.update { it.copy(streamSurface = StreamSurface.InTab) }
    }

    /** Sign-out closes every Tree tab and panel: the next sign-in starts clean. */
    fun clearForSignOut() {
        seenTerminalIds = emptySet()
        _uiState.value = TreeUiState()
    }

    fun toggleTreeVisible() {
        _uiState.update { it.copy(treeVisible = !it.treeVisible) }
    }

    fun setTreeVisible(visible: Boolean) {
        _uiState.update { it.copy(treeVisible = visible) }
    }

    fun toggleTabsVisible() {
        _uiState.update { it.copy(tabsVisible = !it.tabsVisible) }
    }

    fun setTabsVisible(visible: Boolean) {
        _uiState.update { it.copy(tabsVisible = visible) }
    }

    fun setHostFilter(filter: String) {
        _uiState.update { it.copy(hostFilter = filter) }
    }

    /** Posts a message, folding an equal or wrapped duplicate into the one already shown. */
    fun postMessage(message: String) {
        _uiState.update { it.copy(message = mergeMessage(it.message, message)) }
    }

    fun clearMessage() {
        _uiState.update { it.copy(message = null) }
    }

    companion object {
        fun provideFactory(
            workspaceRepo: WorkspaceTreeRepository,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = TreeViewModel(workspaceRepo) as T
        }
    }
}
