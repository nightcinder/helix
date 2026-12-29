package com.onyxlens.helix.ui.tree

import com.onyxlens.helix.core.model.DockerContainerAction
import com.onyxlens.helix.core.model.DockerStackAction
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.ui.cockpit.MediaChoice
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.DesktopViewModel
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.TreeViewModel
import com.onyxlens.helix.ui.stream.isFromAnotherPcThan

/**
 * Glue between tree gestures and the existing ViewModels (terminal, stream, dashboard/WOL, workspace repo).
 * Plain class so every layout (phone, XR Home Space, XR Full Space) shares the same behaviour.
 */
class TreeController(
    private val tree: TreeViewModel,
    private val terminal: TerminalViewModel,
    private val stream: StreamViewModel,
    private val dashboard: DashboardViewModel,
    private val desktop: DesktopViewModel? = null,
    /** Opens the House tab at the room whose row was tapped. */
    private val onOpenHouseRoom: ((String) -> Unit)? = null,
    /** Opens the Media tab at the source whose row was tapped. */
    private val onOpenMediaSource: ((MediaChoice) -> Unit)? = null,
    /** False in a build where House is not enabled: no Tree gesture may open a House tab. */
    private val houseEnabled: Boolean = true,
) {
    /** Expand/collapse a row; expanding a host loads its Docker tree. */
    fun toggle(row: TreeRow) {
        val node = row.node
        if (node is TreeNode.Host) {
            tree.expandHost(node.key, node.hostId)
        } else if (node !is TreeNode.Room && node !is TreeNode.MediaSource) {
            tree.toggleExpanded(node.key)
        }
    }

    /** Row tap: containers open their logs, rooms/media open their place, hosts and stacks expand. */
    fun tap(row: TreeRow): Boolean {
        val node = row.node
        return when (node) {
            is TreeNode.Container -> perform(node, NodeAction.LOGS)
            is TreeNode.Room -> if (!houseEnabled) {
                false
            } else {
                onOpenHouseRoom?.invoke(node.roomId)
                openGlobal(TabKind.HOUSE)
            }
            is TreeNode.MediaSource -> {
                onOpenMediaSource?.invoke(node.choice)
                openGlobal(TabKind.MEDIA)
            }
            is TreeNode.House -> when {
                !houseEnabled -> false
                node.roomCount > 0 -> {
                    toggle(row)
                    false
                }
                else -> openGlobal(TabKind.HOUSE)
            }
            is TreeNode.Media -> if (node.sourceCount > 0) {
                toggle(row)
                false
            } else {
                openGlobal(TabKind.MEDIA)
            }
            else -> {
                toggle(row)
                false
            }
        }
    }

    /** Runs an overflow-menu action. Returns true when it opened or selected a content tab. */
    fun perform(node: TreeNode, action: NodeAction): Boolean {
        val host = dashboard.uiState.value.hosts.firstOrNull { it.id == node.hostId }
        val hostName = host?.displayName ?: node.label
        when (action) {
            NodeAction.TERMINAL -> {
                return when (node) {
                    is TreeNode.Container -> {
                        val terminalId = terminal.openDockerConsoleTab(
                            node.hostId, hostName, node.container.id, node.container.displayName,
                        )
                        activate(
                            contentTab(
                                TabKind.TERMINAL, node.hostId, hostName,
                                containerName = node.container.displayName,
                                terminalTabId = terminalId,
                            ),
                        )
                        true
                    }
                    else -> openTerminal(host ?: return false)
                }
            }
            NodeAction.FILES -> return open(contentTab(TabKind.FILES, node.hostId, hostName))
            NodeAction.METRICS -> return open(contentTab(TabKind.METRICS, node.hostId, hostName))
            NodeAction.STREAM -> {
                host ?: return false
                return open(host.streamTab())
            }
            NodeAction.DESKTOP -> {
                host?.takeIf { it.offersDesktop } ?: return false
                desktop?.open(host) ?: return false
                return open(contentTab(TabKind.DESKTOP, host.id, host.displayName))
            }
            NodeAction.LOGS -> {
                val c = (node as? TreeNode.Container)?.container ?: return false
                return open(contentTab(TabKind.LOGS, node.hostId, hostName, c.id, c.displayName))
            }
            NodeAction.WAKE -> host?.let { dashboard.wakeHost(it) }
            NodeAction.START -> containerAction(node, DockerContainerAction.START)
            NodeAction.UP -> (node as? TreeNode.Stack)?.let {
                tree.stackAction(it.hostId, it.name, DockerStackAction.UP)
            }
            NodeAction.STOP -> when (node) {
                is TreeNode.Container -> containerAction(node, DockerContainerAction.STOP)
                is TreeNode.Stack -> tree.stackAction(node.hostId, node.name, DockerStackAction.DOWN)
                else -> Unit
            }
            NodeAction.RESTART -> when (node) {
                is TreeNode.Container -> containerAction(node, DockerContainerAction.RESTART)
                is TreeNode.Stack -> tree.stackAction(node.hostId, node.name, DockerStackAction.RESTART)
                else -> Unit
            }
            NodeAction.PULL -> (node as? TreeNode.Stack)?.let {
                tree.stackAction(it.hostId, it.name, DockerStackAction.PULL)
            }
            NodeAction.REFRESH -> if (node.hostId != NO_HOST_ID) tree.loadHost(node.hostId)
        }
        return false
    }

    /** Opens a new SSH terminal tab on [host] and activates its corresponding [ContentTab]. */
    fun openTerminal(host: TermixHost): Boolean {
        if (!host.enableTerminal) return false
        val terminalId = terminal.openHostSshTab(host)
        activate(
            contentTab(
                TabKind.TERMINAL,
                hostId = host.id,
                hostName = host.displayName,
                terminalTabId = terminalId,
            ),
        )
        return true
    }

    fun runSnippet(hostId: Long, snippetId: Long) = dashboard.executeSnippet(snippetId, hostId)

    fun openGlobal(kind: TabKind): Boolean {
        if (kind == TabKind.HOUSE && !houseEnabled) return false
        val tab = contentTab(kind)
        val isOpen = tree.uiState.value.tabs.tabs.any { it.id == tab.id }
        if (kind == TabKind.SNIPPETS && !isOpen) dashboard.snippets.reset()
        return open(tab)
    }

    fun select(tab: ContentTab) = activate(tab)

    fun close(tab: ContentTab) {
        if (tab.kind == TabKind.TERMINAL) tab.terminalTabId?.let { terminal.closeTab(it) }
        if (tab.kind == TabKind.DESKTOP) tab.hostId?.let { desktop?.close(it) }
        // Closing the stream tab ends the stream. There is no clean way to know whether a detached stream
        // window (another Activity with its own StreamViewModel) is showing the same session, so it is
        // stopped regardless; the detached window can reconnect. The stream of another PC has a tab of its own.
        if (tab.kind == TabKind.STREAM) {
            val hosts = dashboard.uiState.value.hosts
            // Termix may have a new address for it by now.
            val addresses = listOfNotNull(tab.address, hosts.firstOrNull { it.id == tab.hostId }?.ip)
            val session = stream.uiState.value.streamState
            // The PC of the tab may have left the list. Then the one that streams tells whether it is another.
            val another = if (addresses.isNotEmpty()) {
                addresses.all(session::isFromAnotherPcThan)
            } else {
                hosts.any { it.ip == session.session?.hostIp }
            }
            if (!another) stream.disconnect()
        }
        tree.closeTab(tab.id)
    }

    private fun containerAction(node: TreeNode, action: DockerContainerAction) {
        (node as? TreeNode.Container)?.let { tree.containerAction(it.hostId, it.container.id, action) }
    }

    private fun open(tab: ContentTab): Boolean {
        activate(tab)
        return true
    }

    /** Opens/selects [tab] and syncs the per-kind ViewModel selection (terminal tab, stream host). */
    private fun activate(tab: ContentTab) {
        tree.openTab(tab)
        if (tab.kind != TabKind.DESKTOP && !tab.kind.isAside) desktop?.deactivate()
        when (tab.kind) {
            TabKind.TERMINAL -> tab.terminalTabId?.let { terminal.selectTab(it) }
            TabKind.STREAM -> tab.streamPc(dashboard.uiState.value.hosts)?.let { stream.selectHost(it) }
            TabKind.DESKTOP -> tab.hostId?.let { desktop?.activate(it) }
            else -> Unit
        }
    }
}
