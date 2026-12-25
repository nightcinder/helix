package com.onyxlens.helix.ui.tree

import androidx.compose.runtime.Immutable
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.core.model.TerminalTabState
import com.onyxlens.helix.core.model.TerminalTarget
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.ui.state.StreamUiState
import com.onyxlens.helix.ui.stream.isStreamUnderWay

/** Kinds of content a tab in the detail area can show (concept A: connection tree + tabs). */
enum class TabKind(val label: String) {
    TERMINAL("Terminal"),
    FILES("Files"),
    LOGS("Logs"),
    STREAM("Stream"),
    METRICS("Metrics"),
    ALERTS("Alerts"),
    SESSION("Session"),
    SNIPPETS("Snippets"),
    HOUSE("House"),
    ;

    /** Global tabs are not bound to a tree node and exist at most once. */
    val isGlobal: Boolean get() = this == ALERTS || this == SESSION || this == SNIPPETS || this == HOUSE
}

/**
 * One open tab. [id] is stable for non-terminal kinds, so re-opening the same view from the tree
 * selects the existing tab instead of stacking duplicates. Terminal tabs wrap a TerminalViewModel
 * tab ([terminalTabId]); several terminals may be open for the same node.
 */
data class ContentTab(
    val id: String,
    val kind: TabKind,
    val title: String,
    val hostId: Long? = null,
    val containerId: String? = null,
    val terminalTabId: String? = null,
    /** Of the PC of a stream tab. Termix may not list that PC, or only later. */
    val address: String? = null,
)

fun contentTab(
    kind: TabKind,
    hostId: Long? = null,
    hostName: String = "",
    containerId: String? = null,
    containerName: String? = null,
    terminalTabId: String? = null,
    address: String? = null,
): ContentTab {
    val id = when {
        kind == TabKind.TERMINAL -> "term:${terminalTabId.orEmpty()}"
        kind.isGlobal -> kind.name.lowercase()
        // By address, which stays the same when Termix lists the PC later.
        kind == TabKind.STREAM -> "stream:${address ?: hostId ?: "-"}"
        else -> listOf(kind.name.lowercase(), hostId?.toString() ?: "-", containerId ?: "-").joinToString(":")
    }
    val subject = containerName?.takeIf { it.isNotBlank() } ?: hostName.takeIf { it.isNotBlank() }
    val title = if (kind.isGlobal || subject == null) kind.label else "${kind.label} · $subject"
    return ContentTab(
        id = id,
        kind = kind,
        title = title,
        hostId = hostId,
        containerId = containerId,
        terminalTabId = terminalTabId,
        address = address,
    )
}

/** The PC of a stream tab. One that Termix does not list has no id, only the address and name that the tab keeps. */
internal fun ContentTab.streamPc(hosts: List<TermixHost>): TermixHost? =
    hosts.firstOrNull { if (hostId != null) it.id == hostId else it.ip == address }
        ?: address?.let { unlistedPc(it, title.substringAfter(" · ", it)) }

internal fun unlistedPc(address: String, name: String?): TermixHost =
    TermixHost(id = TermixHost.NOT_IN_TERMIX, name = name ?: address, ip = address)

/** The tab for the stream of this PC. */
internal fun TermixHost.streamTab(): ContentTab = contentTab(
    TabKind.STREAM,
    hostId = id.takeIf { it != TermixHost.NOT_IN_TERMIX },
    hostName = displayName,
    address = ip.ifBlank { null },
)

/** Content tab wrapping a terminal ViewModel tab that may have been opened outside the tree. */
fun terminalContentTab(tab: TerminalTabState): ContentTab {
    val target = tab.target
    return contentTab(
        TabKind.TERMINAL,
        hostId = target.hostId,
        hostName = target.hostName,
        containerName = (target as? TerminalTarget.DockerConsole)?.containerName,
        terminalTabId = tab.id,
    )
}

/**
 * Mirrors the terminal ViewModel tab list into the tree tabs: terminals opened elsewhere (trackpad deck,
 * docker console) get a tab, and tabs whose terminal was closed elsewhere are dropped. A tab is dropped only
 * once its terminal id has been seen in the terminal list, so a tab opened in the tree just before the
 * terminal list catches up survives. New tabs never steal the active selection. Returns the new tabs and
 * the updated seen set.
 */
fun syncTerminalTabs(
    tabs: TabsState,
    terminals: List<TerminalTabState>,
    seen: Set<String>,
): Pair<TabsState, Set<String>> {
    val ids = terminals.map { it.id }.toSet()
    var next = tabs
    tabs.tabs
        .filter { it.kind == TabKind.TERMINAL && it.terminalTabId in seen && it.terminalTabId !in ids }
        .forEach { next = next.close(it.id) }
    val known = next.tabs.mapNotNull { it.terminalTabId }.toSet()
    terminals.filter { it.id !in known }.forEach { t ->
        val active = next.activeId
        next = next.open(terminalContentTab(t))
        if (active != null) next = next.select(active)
    }
    return next to (seen + ids)
}

/** Immutable open-tabs state: insertion order only (tabs are never reordered). */
@Immutable
data class TabsState(
    val tabs: List<ContentTab> = emptyList(),
    val activeId: String? = null,
) {
    val active: ContentTab? get() = tabs.firstOrNull { it.id == activeId }

    /** Opens [tab], or selects the open one with its id, which learns its host when it had none. */
    fun open(tab: ContentTab): TabsState = if (tabs.any { it.id == tab.id }) {
        TabsState(tabs.map { if (it.id == tab.id && it.hostId == null) tab else it }, tab.id)
    } else {
        TabsState(tabs + tab, tab.id)
    }

    fun select(id: String): TabsState = if (tabs.any { it.id == id }) copy(activeId = id) else this

    /** Closing the active tab activates its right neighbour, else its left one. */
    fun close(id: String): TabsState {
        val index = tabs.indexOfFirst { it.id == id }
        if (index < 0) return this
        val remaining = tabs.filterNot { it.id == id }
        val nextActive = when {
            activeId != id -> activeId
            else -> (remaining.getOrNull(index) ?: remaining.lastOrNull())?.id
        }
        return TabsState(remaining, nextActive)
    }
}

/**
 * Synchronously resolves frame-1 Tree tabs when switching from Panels to Tree while an in-app
 * Moonlight stream is under way (`activeTransport != EXTERNAL_NATIVE`).
 */
fun resolveEffectiveTreeTabs(
    tabs: TabsState,
    streamUiState: StreamUiState,
    hosts: List<TermixHost>,
): TabsState = resolveEffectiveTreeTabs(
    tabs = tabs,
    streamState = streamUiState.streamState,
    targetHostIp = streamUiState.config.hostIp,
    hosts = hosts,
)

fun resolveEffectiveTreeTabs(
    tabs: TabsState,
    streamState: com.onyxlens.helix.core.model.StreamConnectionState,
    targetHostIp: String,
    hosts: List<TermixHost>,
): TabsState {
    val isActiveStream = isStreamUnderWay(streamState) &&
        streamState.activeTransport != StreamTransportMode.EXTERNAL_NATIVE
    if (!isActiveStream || tabs.active?.kind == TabKind.STREAM) {
        return tabs
    }
    val resolvedIp = streamState.targetHostIp.ifBlank { targetHostIp }
    // A PC that Termix does not list keeps its own name. Another one would only be a guess.
    val streamHost = if (resolvedIp.isNotBlank()) {
        hosts.firstOrNull { it.ip == resolvedIp }
    } else {
        hosts.firstOrNull { isStreamHost(it) } ?: hosts.firstOrNull()
    }
    return tabs.open((streamHost ?: unlistedPc(resolvedIp, streamState.session?.hostName)).streamTab())
}
