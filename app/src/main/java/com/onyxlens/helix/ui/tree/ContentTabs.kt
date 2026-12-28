package com.onyxlens.helix.ui.tree

import androidx.compose.runtime.Immutable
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
    SETTINGS("Settings"),
    SNIPPETS("Snippets"),
    HOUSE("House"),
    MEDIA("Media"),
    DESKTOP("Desktop"),
    ;

    /** Global tabs are not bound to a tree node and exist at most once. */
    val isGlobal: Boolean get() = this in setOf(ALERTS, SETTINGS, SNIPPETS, HOUSE, MEDIA)

    /** Opened for a moment, over what the user works with. A running stream stays under it. */
    val isAside: Boolean get() = this == SETTINGS || this == MEDIA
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
        // By host, so an address change keeps the tab; a PC Termix does not list yet uses its address.
        kind == TabKind.STREAM -> "stream:${hostId ?: address ?: "-"}"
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
    terminals.filter { it.id !in known }.forEach { next = next.add(terminalContentTab(it)) }
    return next to (seen + ids)
}

/**
 * Immutable open-tabs state: insertion order only (tabs are never reordered). [underId] is the tab that the user works
 * with: the active one, or the one that an aside tab lies over and goes back to.
 */
@Immutable
data class TabsState(
    val tabs: List<ContentTab> = emptyList(),
    val activeId: String? = null,
    val underId: String? = activeId,
) {
    val active: ContentTab? get() = tabs.firstOrNull { it.id == activeId }
    val under: ContentTab? get() = tabs.firstOrNull { it.id == underId }

    /** Opens [tab], or selects the open one with its id, which learns its host when it had none. */
    fun open(tab: ContentTab): TabsState = add(tab).activate(tab.id)

    /** The same without selecting it, unless it is the only one. */
    fun add(tab: ContentTab): TabsState {
        adoptWhenListed(tab)?.let { return it }
        val known = tabs.any { it.id == tab.id }
        val next = if (known) tabs.map { if (it.id == tab.id && it.hostId == null) tab else it } else tabs + tab
        return copy(tabs = next).let { if (activeId == null) it.activate(tab.id) else it }
    }

    /** An address-keyed tab of a PC that Termix did not list yet becomes the host-keyed tab once it is listed. */
    private fun adoptWhenListed(tab: ContentTab): TabsState? {
        val unlisted = tab
            .takeIf { it.kind == TabKind.STREAM && it.hostId != null && it.address != null }
            ?.let { listed ->
                tabs.firstOrNull { it.kind == TabKind.STREAM && it.hostId == null && it.address == listed.address }
            } ?: return null
        val next = if (tabs.any { it.id == tab.id }) {
            tabs.filterNot { it.id == unlisted.id }
        } else {
            tabs.map { if (it.id == unlisted.id) tab else it }
        }
        return copy(
            tabs = next,
            activeId = if (activeId == unlisted.id) tab.id else activeId,
            underId = if (underId == unlisted.id) tab.id else underId,
        )
    }

    fun select(id: String): TabsState = if (tabs.any { it.id == id }) activate(id) else this

    /** Closing the active tab goes back to the one under it, else to its right neighbour, else to its left one. */
    fun close(id: String): TabsState {
        val index = tabs.indexOfFirst { it.id == id }
        if (index < 0) return this
        val left = copy(tabs = tabs.filterNot { it.id == id })
        val next = left.under ?: left.tabs.getOrNull(index) ?: left.tabs.lastOrNull()
        return if (activeId == id) left.activate(next?.id) else left
    }

    private fun activate(id: String?): TabsState {
        val aside = tabs.firstOrNull { it.id == id }?.kind?.isAside == true
        return copy(activeId = id, underId = if (aside) underId else id)
    }
}

/**
 * The Tree desktop tab to select for Panels' active desktop, or null when Tree needs no change.
 * An aside tab over this desktop keeps its place because the desktop is already selected underneath it.
 */
@Suppress("ReturnCount")
internal fun desktopTabToSync(tabs: TabsState, host: TermixHost, activeHostId: Long?): ContentTab? {
    if (activeHostId != host.id || !host.offersDesktop) return null
    val existing = tabs.tabs.firstOrNull { it.kind == TabKind.DESKTOP && it.hostId == host.id }
        ?: return contentTab(TabKind.DESKTOP, host.id, host.displayName)
    if (tabs.activeId == existing.id) return null
    val asideOverDesktop = tabs.active?.kind?.isAside == true &&
        tabs.under?.kind == TabKind.DESKTOP &&
        tabs.under?.hostId == host.id
    return existing.takeUnless { asideOverDesktop }
}

/**
 * Synchronously resolves frame-1 Tree tabs when switching from Panels to Tree while an in-app
 * Moonlight stream is under way.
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
    val isActiveStream = isStreamUnderWay(streamState)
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
