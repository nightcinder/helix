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
        isAlternateScreen = activeSnapshot?.isAlternateScreen == true,
    )

    fun toViewportState(): TerminalViewportState = TerminalViewportState(
        hasActiveTab = tabs.isNotEmpty(),
        isConnected = activeTab?.state == TerminalConnectionState.Connected,
        activeSnapshot = activeSnapshot,
        activeRenderedSnapshot = activeRenderedSnapshot,
    )
}

/** Tab bar + bar slice so terminal output frames do not recompose terminal chrome or sibling panels. */
@Immutable
data class TerminalChromeState(
    val tabs: List<TerminalTabState> = emptyList(),
    val activeTabId: String? = null,
    val isAlternateScreen: Boolean = false,
) {
    val activeTab: TerminalTabState?
        get() = tabs.firstOrNull { it.id == activeTabId } ?: tabs.firstOrNull()
}

/** Viewport-only slice observed inside `TerminalViewport` so output ticks stay isolated to the viewport leaf. */
@Immutable
data class TerminalViewportState(
    val hasActiveTab: Boolean = false,
    val isConnected: Boolean = false,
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

    /** Text that no shell has taken. Each window has its own. */
    val drafts = TerminalDrafts()

    /** Each window has its own, because each has its own focus. */
    val keysWish = TerminalKeysWish()

    /** What the transport last said about each tab. The repository's list only holds how a tab began. */
    private val reported = HashMap<String, TerminalEvent.StateChanged>()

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
                reported.clear()
                drafts.keepOnly(emptySet())
                drafts.fieldOpen = false
                keysWish.drop()
                _uiState.update {
                    it.copy(
                        tabs = emptyList(),
                        activeTabId = null,
                        buffers = emptyMap(),
                        snapshots = emptyMap(),
                        renderedSnapshots = emptyMap(),
                    )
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
                        report(event)
                        if (event.state == TerminalConnectionState.Connected) sendSizeOnConnect(event.tabId)
                    }
                    // The state that comes with it carries the reason.
                    is TerminalEvent.Error -> Unit
                    is TerminalEvent.DataExpired -> report(
                        TerminalEvent.StateChanged(
                            tabId = event.tabId,
                            state = TerminalConnectionState.DataExpired,
                            message = event.reason,
                        ),
                    )
                }
            }
        }
    }

    private fun report(change: TerminalEvent.StateChanged) {
        reported[change.tabId] = change
        _uiState.update { current ->
            current.copy(tabs = current.tabs.map { if (it.id == change.tabId) it.after(change) else it })
        }
    }

    private fun TerminalTabState.after(change: TerminalEvent.StateChanged): TerminalTabState = copy(
        state = change.state,
        sessionId = change.sessionId ?: sessionId,
        errorMessage = change.message,
        problem = change.problem,
        attempt = change.attempt,
    )

    private fun observeWorkspaceTabs() {
        viewModelScope.launch {
            workspaceRepo.terminalTabs.collect { tabs ->
                val ids = tabs.mapTo(HashSet()) { it.id }
                val previousActive = _uiState.value.activeTabId
                reported.keys.retainAll(ids)
                drafts.keepOnly(ids)
                keysWish.keepOnly(ids)
                if (previousActive != null && previousActive !in ids) keysWish.dropFor(previousActive)
                val current = tabs.map { tab ->
                    (reported[tab.id] ?: transport.lastState(tab.id))?.let { tab.after(it) } ?: tab
                }
                _uiState.update { state ->
                    // A tab can be closed in another window.
                    state.copy(
                        tabs = current,
                        activeTabId = state.activeTabId?.takeIf { it in ids } ?: tabs.firstOrNull()?.id,
                    )
                }
                val nowActive = _uiState.value.activeTabId
                if (nowActive != previousActive) drafts.cameToFront(nowActive)
            }
        }
    }

    private fun hasTab(tabId: String): Boolean = _uiState.value.tabs.any { it.id == tabId }

    private fun isConnected(tabId: String): Boolean =
        _uiState.value.tabs.firstOrNull { it.id == tabId }?.state == TerminalConnectionState.Connected

    /** Somebody wants the active tab connected again, now. */
    fun reconnect() {
        val activeId = _uiState.value.activeTab?.id ?: return
        keysWish.ask(activeId)
        viewModelScope.launch { transport.reconnect(activeId) }
    }

    /** The one way out of a locked key. It brings back every locked tab. */
    fun signInAgain() {
        keysWish.ask(_uiState.value.activeTab?.id)
        viewModelScope.launch { transport.signInAgain() }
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

    /** Somebody picked this tab, so its terminal gets the keyboard. */
    fun selectTab(tabId: String) {
        keysWish.ask(tabId)
        showTab(tabId)
    }

    /** Brings a tab to the front without anybody asking for it now. */
    fun showTab(tabId: String) {
        val previous = _uiState.value.activeTabId
        if (previous != tabId && keysWish.forTabId != tabId) keysWish.drop()
        _uiState.update { it.copy(activeTabId = tabId) }
        if (previous != tabId) drafts.cameToFront(tabId)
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
        val closingActive = _uiState.value.activeTabId == tabId
        reported.remove(tabId)
        drafts.forget(tabId)
        bufferRegistry.remove(tabId)
        _uiState.update { current ->
            val remaining = current.tabs.filterNot { it.id == tabId }
            val nextActive = if (current.activeTabId == tabId) remaining.firstOrNull()?.id else current.activeTabId
            current.copy(
                tabs = remaining,
                activeTabId = nextActive,
                buffers = current.buffers - tabId,
                snapshots = current.snapshots - tabId,
                renderedSnapshots = current.renderedSnapshots - tabId,
            )
        }
        if (closingActive) drafts.cameToFront(_uiState.value.activeTabId)
        keysWish.dropFor(tabId)
        if (closingActive || _uiState.value.tabs.isEmpty()) keysWish.drop()
        workspaceRepo.closeTerminalTab(tabId)
        viewModelScope.launch {
            transport.disconnect(tabId)
            bufferRegistry.remove(tabId)
        }
    }

    /** Whoever opens the field wants to write in it, and whoever closes it goes on in the terminal. */
    fun toggleField() {
        drafts.fieldOpen = !drafts.fieldOpen
        keysWish.ask(_uiState.value.activeTab?.id)
    }

    /**
     * Between a press on Write and the moment its field has the focus the terminal still gets the keys. They are meant
     * for the field, and the shell must not see them. True when [typed] went there.
     */
    internal fun keepForTheField(typed: String): Boolean {
        val tab = _uiState.value.activeTabId
        val forThisTab = keysWish.forTabId == null || keysWish.forTabId == tab
        val onTheWay = drafts.fieldOpen && keysWish.asked && forThisTab
        if (tab == null || !onTheWay) return false
        drafts.keepTyped(tab, typed)
        return true
    }

    /** Sends typed text to the active shell, or keeps it in the Write field without a shell. */
    fun sendInput(data: String) = type(data, asText = data)

    /** Keys as a terminal sends them. */
    fun sendRawInput(raw: String) = type(raw, asText = raw)

    /** The one way for a key: a shell takes it, or its text waits in the field. */
    private fun type(keys: String, asText: String) {
        val activeId = _uiState.value.activeTabId?.takeIf { keys.isNotEmpty() } ?: return
        if (!isConnected(activeId)) {
            keep(activeId, asText)
            return
        }
        viewModelScope.launch {
            if (!transport.trySendInput(activeId, keys) && hasTab(activeId)) keep(activeId, asText)
        }
    }

    private fun keep(tabId: String, asText: String) {
        if (!hasTab(tabId)) return
        drafts.keepTyped(tabId, asText, openField = _uiState.value.activeTabId == tabId)
        goOnInTheField(tabId)
    }

    /**
     * The rest of a line follows its beginning into the field. Else a shell that is up by then gets only the end.
     * Whoever went elsewhere in between stays there.
     */
    private fun goOnInTheField(tabId: String) {
        val inView = drafts.fieldOpen && _uiState.value.activeTabId == tabId
        if (inView && keysWish.isInTerminal && drafts.textOf(tabId).isNotEmpty()) keysWish.ask(tabId)
    }

    /** Sends clipboard text to the active terminal session, using bracketed paste when enabled by the shell. */
    fun pasteText(text: String) = pasteAndReport(text) {}

    /** Sends clipboard text and reports whether it reached the shell, was kept in Write, or did nothing. */
    internal fun pasteAndReport(text: String, onOutcome: (PasteOutcome) -> Unit) {
        val activeId = _uiState.value.activeTabId?.takeIf { text.isNotEmpty() }
        when {
            activeId == null -> onOutcome(PasteOutcome.NOTHING)
            !isConnected(activeId) -> {
                keepPasted(activeId, text)
                onOutcome(PasteOutcome.KEPT_IN_WRITE)
            }
            else -> viewModelScope.launch { onOutcome(sendPaste(activeId, text)) }
        }
    }

    private suspend fun sendPaste(tabId: String, text: String): PasteOutcome = when {
        transport.trySendInput(tabId, encodePaste(text)) -> PasteOutcome.SENT
        !hasTab(tabId) -> PasteOutcome.NOTHING
        else -> {
            keepPasted(tabId, text)
            PasteOutcome.KEPT_IN_WRITE
        }
    }

    private fun keepPasted(tabId: String, text: String) {
        drafts.append(tabId, text, openField = _uiState.value.activeTabId == tabId)
        goOnInTheField(tabId)
    }

    private fun encodePaste(text: String): String =
        Vt100KeyEncoder.encodePaste(text, bracketed = _uiState.value.activeSnapshot?.bracketedPasteMode == true)

    /** Sends what is in the field, with Enter. Without a shell it stays where it is. */
    fun sendDraft() {
        val activeId = _uiState.value.activeTabId ?: return
        if (drafts.textOf(activeId).isBlank() || !isConnected(activeId)) return
        val text = drafts.take(activeId)
        // The Enter behind the last line is the one that this press sends.
        val lines = text.trimEnd('\n')
        viewModelScope.launch {
            val payload = if ('\n' in lines) encodePaste(lines) + ENTER else lines + ENTER
            if (!transport.trySendInput(activeId, payload) && hasTab(activeId)) {
                drafts.putBack(activeId, text, openField = _uiState.value.activeTabId == activeId)
            }
        }
    }

    /** Attaches or creates the Helix tmux session on the active connected shell. */
    fun attachTmux() {
        val activeId = _uiState.value.activeTabId?.takeIf(::isConnected) ?: return
        viewModelScope.launch { transport.attachTmux(activeId, TMUX_SESSION) }
    }

    fun sendSpecialKey(key: SpecialTerminalKey) = sendRawInput(key.sequence)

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
        private const val ENTER = "\r"
        private const val TMUX_SESSION = "helix"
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

/** What came of a paste: sent to the shell, kept in the Write field, or nothing to paste. */
enum class PasteOutcome { NOTHING, SENT, KEPT_IN_WRITE }

/** Special keys sent by the on-glasses keyboard. */
enum class SpecialTerminalKey(val sequence: String) {
    ESC(Vt100SpecialKey.ESC.sequence),
    ENTER(Vt100SpecialKey.ENTER.sequence),
}
