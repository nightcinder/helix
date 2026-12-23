package com.onyxlens.helix.ui.state

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.onyxlens.helix.core.api.WorkspaceTreeRepository
import com.onyxlens.helix.core.model.TerminalConnectionState
import com.onyxlens.helix.core.model.TerminalSessionConfig
import com.onyxlens.helix.core.model.TerminalSize
import com.onyxlens.helix.core.model.TerminalTabState
import com.onyxlens.helix.core.model.TerminalTarget
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.terminal.TerminalEvent
import com.onyxlens.helix.core.terminal.TerminalTransport
import com.onyxlens.helix.terminal.TerminalBufferRegistry
import com.onyxlens.helix.terminal.TerminalScreenSnapshot
import com.onyxlens.helix.terminal.Vt100ArrowKey
import com.onyxlens.helix.terminal.Vt100KeyEncoder
import com.onyxlens.helix.terminal.Vt100SpecialKey
import com.onyxlens.helix.ui.terminal.buildTerminalAnnotatedString
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Collections
import java.util.UUID
import java.util.WeakHashMap

@Immutable
data class RenderedTerminalSnapshot(
    val snapshot: TerminalScreenSnapshot,
    val annotated: AnnotatedString,
)

@Immutable
data class TerminalUiState(
    val tabs: List<TerminalTabState> = emptyList(),
    val activeTabId: String? = null,
    // Full scrollback text is no longer built per chunk (O(scrollback)); the UI renders [snapshots].
    // Kept for API compatibility; use TerminalBufferRegistry.fullText(tabId) when text is needed.
    val buffers: Map<String, String> = emptyMap(),
    val snapshots: Map<String, TerminalScreenSnapshot> = emptyMap(),
    val renderedSnapshots: Map<String, RenderedTerminalSnapshot> = emptyMap(),
    val isCtrlActive: Boolean = false,
    val isAltActive: Boolean = false,
    val errorMessage: String? = null,
) {
    val activeTab: TerminalTabState?
        get() = tabs.firstOrNull { it.id == activeTabId } ?: tabs.firstOrNull()

    val activeBufferText: String
        get() = activeTabId?.let { buffers[it] } ?: ""

    val activeSnapshot: TerminalScreenSnapshot?
        get() = activeTabId?.let { snapshots[it] }

    val activeRenderedSnapshot: AnnotatedString?
        get() = activeTabId?.let { id ->
            renderedSnapshots[id]?.takeIf { it.snapshot === snapshots[id] }?.annotated
        }

    fun toChromeState(): TerminalChromeState = TerminalChromeState(
        tabs = tabs,
        activeTabId = activeTabId,
        activeTitle = activeSnapshot?.title,
        isAlternateScreen = activeSnapshot?.isAlternateScreen == true,
        isCtrlActive = isCtrlActive,
        isAltActive = isAltActive,
    )

    fun toViewportState(): TerminalViewportState = TerminalViewportState(
        hasActiveTab = tabs.isNotEmpty(),
        activeSnapshot = activeSnapshot,
        activeRenderedSnapshot = activeRenderedSnapshot,
    )
}

/** Tab bar + modifier bar slice so terminal output frames do not recompose terminal chrome or sibling panels. */
@Immutable
data class TerminalChromeState(
    val tabs: List<TerminalTabState> = emptyList(),
    val activeTabId: String? = null,
    val activeTitle: String? = null,
    val isAlternateScreen: Boolean = false,
    val isCtrlActive: Boolean = false,
    val isAltActive: Boolean = false,
)

/** Viewport-only slice observed inside `TerminalViewport` so output ticks stay isolated to the viewport leaf. */
@Immutable
data class TerminalViewportState(
    val hasActiveTab: Boolean = false,
    val activeSnapshot: TerminalScreenSnapshot? = null,
    val activeRenderedSnapshot: AnnotatedString? = null,
)

@Stable
class TerminalViewModel(
    private val transport: TerminalTransport,
    private val workspaceRepo: WorkspaceTreeRepository,
    private val bufferRegistry: TerminalBufferRegistry = TerminalBufferRegistry.shared,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        TerminalUiState(snapshots = bufferRegistry.snapshots.value)
    )
    val uiState: StateFlow<TerminalUiState> = _uiState.asStateFlow()

    // Only the focused window may resize; MainActivity never calls setWindowFocused so it stays true.
    @Volatile
    private var windowFocused = true
    private var lastSize: Pair<Int, Int>? = null

    init {
        // Buffers are written once per Output event by the registry, shared across windows.
        bufferRegistry.attach(transport)
        observeBufferSnapshots()
        observeTerminalEvents()
        observeWorkspaceTabs()
        observeWorkspaceClears()
    }

    private fun observeWorkspaceClears() {
        viewModelScope.launch {
            workspaceRepo.workspaceClears.drop(1).collect {
                _uiState.update {
                    it.copy(activeTabId = null, isCtrlActive = false, isAltActive = false, errorMessage = null)
                }
            }
        }
    }

    private fun observeBufferSnapshots() {
        viewModelScope.launch {
            bufferRegistry.snapshots.collectLatest { snaps ->
                val currentRendered = _uiState.value.renderedSnapshots
                val nextRendered = withContext(bufferRegistry.backgroundContext) {
                    buildRenderedSnapshotMap(snaps, currentRendered)
                }
                _uiState.update { it.copy(snapshots = snaps, renderedSnapshots = nextRendered) }
            }
        }
    }

    private fun buildRenderedSnapshotMap(
        snaps: Map<String, TerminalScreenSnapshot>,
        previous: Map<String, RenderedTerminalSnapshot>,
    ): Map<String, RenderedTerminalSnapshot> {
        if (snaps.isEmpty()) return emptyMap()
        val result = HashMap<String, RenderedTerminalSnapshot>(snaps.size)
        for ((tabId, snap) in snaps) {
            val prev = previous[tabId]
            if (prev != null && prev.snapshot === snap) {
                result[tabId] = prev
            } else {
                result[tabId] = RenderedTerminalSnapshot(snap, getOrBuildAnnotated(snap))
            }
        }
        return result
    }

    private fun observeTerminalEvents() {
        viewModelScope.launch {
            transport.events.collect { event ->
                when (event) {
                    is TerminalEvent.Output -> Unit // handled by TerminalBufferRegistry
                    is TerminalEvent.StateChanged -> {
                        _uiState.update { current ->
                            val updatedTabs = current.tabs.map { tab ->
                                if (tab.id == event.tabId) {
                                    tab.copy(state = event.state, sessionId = event.sessionId ?: tab.sessionId)
                                } else tab
                            }
                            current.copy(tabs = updatedTabs)
                        }
                        if (event.state == TerminalConnectionState.Connected) sendSizeOnConnect(event.tabId)
                    }
                    is TerminalEvent.Error -> {
                        _uiState.update { it.copy(errorMessage = event.message) }
                    }
                    is TerminalEvent.DataExpired -> {
                        _uiState.update { current ->
                            val updatedTabs = current.tabs.map { tab ->
                                if (tab.id == event.tabId) {
                                    tab.copy(state = TerminalConnectionState.DataExpired, errorMessage = "DATA_EXPIRED")
                                } else tab
                            }
                            current.copy(tabs = updatedTabs, errorMessage = "Session DEK expired. Re-authentication required.")
                        }
                    }
                }
            }
        }
    }

    private fun observeWorkspaceTabs() {
        viewModelScope.launch {
            workspaceRepo.terminalTabs.collect { tabs ->
                _uiState.update { current ->
                    current.copy(
                        tabs = tabs,
                        activeTabId = current.activeTabId ?: tabs.firstOrNull()?.id
                    )
                }
            }
        }
    }

    /** Opens an SSH tab and returns its tab id. */
    fun openHostSshTab(host: TermixHost, tmuxSession: String? = null): String {
        val tabId = UUID.randomUUID().toString()
        val target = TerminalTarget.SshHost(
            hostId = host.id,
            hostName = host.displayName,
            tmuxSession = tmuxSession,
        )
        val tab = TerminalTabState(
            id = tabId,
            title = target.defaultTitle,
            target = target,
            state = TerminalConnectionState.Connecting,
        )
        workspaceRepo.upsertTerminalTab(tab)
        selectTab(tabId)

        viewModelScope.launch {
            transport.connect(
                TerminalSessionConfig(
                    tabId = tabId,
                    target = target,
                    hostIp = host.ip,
                    hostPort = host.port,
                    hostUsername = host.username,
                    size = connectSize(),
                )
            )
        }
        return tabId
    }

    /** Opens a docker exec console tab and returns its tab id. */
    fun openDockerConsoleTab(hostId: Long, hostName: String, containerId: String, containerName: String): String {
        val tabId = UUID.randomUUID().toString()
        val target = TerminalTarget.DockerConsole(
            hostId = hostId,
            hostName = hostName,
            containerId = containerId,
            containerName = containerName,
        )
        val tab = TerminalTabState(
            id = tabId,
            title = target.defaultTitle,
            target = target,
            state = TerminalConnectionState.Connecting,
        )
        workspaceRepo.upsertTerminalTab(tab)
        selectTab(tabId)

        viewModelScope.launch {
            transport.connect(
                TerminalSessionConfig(
                    tabId = tabId,
                    target = target,
                    size = connectSize(),
                )
            )
        }
        return tabId
    }

    private fun connectSize(): TerminalSize =
        lastSize?.let { (cols, rows) -> TerminalSize(cols = cols, rows = rows) } ?: TerminalSize()

    /**
     * A size measured while the tab was still connecting had no socket or shell to go to, and the viewport does
     * not report it again.
     */
    private fun sendSizeOnConnect(tabId: String) {
        if (!windowFocused || tabId != _uiState.value.activeTabId) return
        lastSize?.let { (cols, rows) -> applySize(tabId, cols, rows) }
    }

    fun selectTab(tabId: String) {
        val previous = _uiState.value.activeTabId
        _uiState.update { it.copy(activeTabId = tabId) }
        workspaceRepo.selectTerminalTab(tabId)
        if (previous != tabId && windowFocused) {
            lastSize?.let { (cols, rows) -> applySize(tabId, cols, rows) }
        }
    }

    fun setWindowFocused(focused: Boolean) {
        val gained = focused && !windowFocused
        windowFocused = focused
        if (gained) {
            val activeId = _uiState.value.activeTabId ?: return
            lastSize?.let { (cols, rows) -> applySize(activeId, cols, rows) }
        }
    }

    private fun applySize(tabId: String, cols: Int, rows: Int) {
        bufferRegistry.resize(tabId, cols, rows)
        viewModelScope.launch {
            transport.resize(tabId, cols, rows)
        }
    }

    fun closeTab(tabId: String) {
        viewModelScope.launch {
            transport.disconnect(tabId)
            bufferRegistry.remove(tabId)
            _uiState.update { current ->
                val remaining = current.tabs.filterNot { it.id == tabId }
                val nextActive = if (current.activeTabId == tabId) remaining.firstOrNull()?.id else current.activeTabId
                val newBuffers = current.buffers - tabId
                val newSnapshots = current.snapshots - tabId
                val newRendered = current.renderedSnapshots - tabId
                current.copy(
                    tabs = remaining,
                    activeTabId = nextActive,
                    buffers = newBuffers,
                    snapshots = newSnapshots,
                    renderedSnapshots = newRendered,
                )
            }
            workspaceRepo.closeTerminalTab(tabId)
        }
    }

    fun sendInput(data: String) {
        val activeId = _uiState.value.activeTabId ?: return
        viewModelScope.launch {
            val toSend = Vt100KeyEncoder.encodeModifiedInput(
                input = data,
                ctrlActive = _uiState.value.isCtrlActive,
                altActive = _uiState.value.isAltActive,
            )
            _uiState.update { it.copy(isCtrlActive = false, isAltActive = false) }
            transport.sendInput(activeId, toSend)
        }
    }

    fun sendRawInput(raw: String) {
        if (raw.isEmpty()) return
        val activeId = _uiState.value.activeTabId ?: return
        viewModelScope.launch {
            transport.sendInput(activeId, raw)
        }
    }

    /** Sends clipboard text to the active terminal session, using bracketed paste when enabled by the shell. */
    fun pasteText(text: String) {
        if (text.isEmpty()) return
        val activeId = _uiState.value.activeTabId ?: return
        val bracketed = _uiState.value.activeSnapshot?.bracketedPasteMode == true
        val payload = Vt100KeyEncoder.encodePaste(text, bracketed = bracketed)
        viewModelScope.launch {
            transport.sendInput(activeId, payload)
        }
    }

    fun sendSpecialKey(key: SpecialTerminalKey) {
        val activeId = _uiState.value.activeTabId ?: return
        viewModelScope.launch {
            when (key) {
                SpecialTerminalKey.ESC -> transport.sendInput(activeId, Vt100KeyEncoder.encodeSpecial(Vt100SpecialKey.ESC))
                SpecialTerminalKey.TAB -> transport.sendInput(activeId, Vt100KeyEncoder.encodeSpecial(Vt100SpecialKey.TAB))
                SpecialTerminalKey.CTRL_C -> transport.sendInput(activeId, Vt100KeyEncoder.encodeSpecial(Vt100SpecialKey.CTRL_C))
                SpecialTerminalKey.UP -> transport.sendInput(activeId, Vt100KeyEncoder.encodeArrow(Vt100ArrowKey.UP))
                SpecialTerminalKey.DOWN -> transport.sendInput(activeId, Vt100KeyEncoder.encodeArrow(Vt100ArrowKey.DOWN))
                SpecialTerminalKey.LEFT -> transport.sendInput(activeId, Vt100KeyEncoder.encodeArrow(Vt100ArrowKey.LEFT))
                SpecialTerminalKey.RIGHT -> transport.sendInput(activeId, Vt100KeyEncoder.encodeArrow(Vt100ArrowKey.RIGHT))
                SpecialTerminalKey.ENTER -> transport.sendInput(activeId, Vt100KeyEncoder.encodeSpecial(Vt100SpecialKey.ENTER))
                SpecialTerminalKey.TOGGLE_CTRL -> _uiState.update { it.copy(isCtrlActive = !it.isCtrlActive) }
                SpecialTerminalKey.TOGGLE_ALT -> _uiState.update { it.copy(isAltActive = !it.isAltActive) }
                SpecialTerminalKey.TMUX_ATTACH -> transport.attachTmux(activeId, "helix")
            }
        }
    }

    fun resize(cols: Int, rows: Int) {
        val activeId = _uiState.value.activeTabId ?: return
        val clampedCols = cols.coerceAtLeast(10)
        val clampedRows = rows.coerceAtLeast(5)
        // Remember this window's size even while unfocused; it is applied once focus is gained.
        lastSize = clampedCols to clampedRows
        if (!windowFocused) return
        applySize(activeId, clampedCols, clampedRows)
    }

    companion object {
        private val renderedCacheLock = Any()
        private val renderedCache: MutableMap<TerminalScreenSnapshot, AnnotatedString> =
            Collections.synchronizedMap(WeakHashMap())

        private fun getOrBuildAnnotated(snapshot: TerminalScreenSnapshot): AnnotatedString {
            synchronized(renderedCacheLock) {
                renderedCache[snapshot]?.let { return it }
            }
            val built = buildTerminalAnnotatedString(
                snapshot = snapshot,
                isAlternateScreen = snapshot.isAlternateScreen,
                showCursor = true,
            )
            synchronized(renderedCacheLock) {
                renderedCache[snapshot] = built
            }
            return built
        }

        fun provideFactory(
            transport: TerminalTransport,
            workspaceRepo: WorkspaceTreeRepository,
            bufferRegistry: TerminalBufferRegistry = TerminalBufferRegistry.shared,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return TerminalViewModel(transport, workspaceRepo, bufferRegistry) as T
            }
        }
    }
}

enum class SpecialTerminalKey {
    ESC, TAB, CTRL_C, UP, DOWN, LEFT, RIGHT, ENTER, TOGGLE_CTRL, TOGGLE_ALT, TMUX_ATTACH
}
