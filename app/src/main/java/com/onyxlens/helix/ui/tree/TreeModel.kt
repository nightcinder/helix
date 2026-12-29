package com.onyxlens.helix.ui.tree

import androidx.compose.runtime.Immutable
import com.onyxlens.helix.core.model.DockerContainer
import com.onyxlens.helix.core.model.DockerStack
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.LiveHostMetrics
import com.onyxlens.helix.core.model.SiteConfig
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.model.WolDevice
import com.onyxlens.helix.ui.cockpit.MediaChoice
import com.onyxlens.helix.ui.stream.offersWake
import com.onyxlens.helix.ui.workspace.hostSummary

/** A node of the connection tree: House, Media, a host > Docker stack > container, or a place child. */
@Immutable
sealed interface TreeNode {
    val key: String
    val hostId: Long
    val label: String

    /** [offersWake] is true when the host is down and there is a way to wake it. */
    data class Host(
        val host: TermixHost,
        val status: HostStatus,
        val offersWake: Boolean = false,
    ) : TreeNode {
        override val key get() = hostKey(host.id)
        override val hostId get() = host.id
        override val label get() = host.displayName
    }

    data class Stack(
        override val hostId: Long,
        val hostName: String,
        val name: String,
        val running: Int,
        val total: Int,
    ) : TreeNode {
        override val key get() = stackKey(hostId, name)
        override val label get() = name
    }

    data class Container(
        override val hostId: Long,
        val hostName: String,
        val container: DockerContainer,
    ) : TreeNode {
        override val key get() = containerKey(hostId, container.id)
        override val label get() = container.displayName
    }

    /** House row above the hosts. [summary] is the real whole-house line, or its state when it has nothing to show. */
    data class House(
        val summary: String?,
        val roomCount: Int,
    ) : TreeNode {
        override val key get() = HOUSE_KEY
        override val hostId get() = NO_HOST_ID
        override val label get() = HOUSE_LABEL
    }

    data class Room(
        val roomId: String,
        val name: String,
        val summary: String,
    ) : TreeNode {
        override val key get() = "$HOUSE_KEY:$roomId"
        override val hostId get() = NO_HOST_ID
        override val label get() = name
    }

    /** Media row above the hosts. [summary] is what plays, or why nothing does. */
    data class Media(
        val summary: String?,
        val sourceCount: Int,
    ) : TreeNode {
        override val key get() = MEDIA_KEY
        override val hostId get() = NO_HOST_ID
        override val label get() = MEDIA_LABEL
    }

    data class MediaSource(
        val choice: MediaChoice,
        val name: String,
        val summary: String,
    ) : TreeNode {
        override val key get() = "$MEDIA_KEY:${choice.name}"
        override val hostId get() = NO_HOST_ID
        override val label get() = name
    }
}

const val NO_HOST_ID = -1L
const val HOUSE_KEY = "house"
const val MEDIA_KEY = "media"

fun hostKey(hostId: Long) = "h:$hostId"
fun stackKey(hostId: Long, stack: String) = "s:$hostId:$stack"
fun containerKey(hostId: Long, containerId: String) = "c:$hostId:$containerId"

/** House row data for [treeRows]: rooms in the order the house gives them. */
@Immutable
data class TreeHouseBranch(
    val summary: String?,
    val rooms: List<TreeHouseRoom>,
)

@Immutable
data class TreeHouseRoom(val id: String, val name: String, val summary: String)

/** Media row data for [treeRows]: the sources this build has, in display order. */
@Immutable
data class TreeMediaBranch(val summary: String?, val sources: List<TreeMediaSource>)

@Immutable
data class TreeMediaSource(val choice: MediaChoice, val name: String, val summary: String)

@Immutable
data class TreeRow(
    val node: TreeNode,
    val depth: Int,
    val expandable: Boolean,
    val expanded: Boolean,
    /** The one line at the right of the row: host summary, stack count, container state, place summary. */
    val stateText: String = "",
    /** Stopped stacks/containers and other attention states use the warning colour. */
    val stateWarning: Boolean = false,
    /** A host whose Docker tree is being read right now. */
    val loading: Boolean = false,
    /** The drawn chevron only shows where there are children (or a host that can still load them). */
    val showChevron: Boolean = expandable,
)

/**
 * Host filter: name, address, hostname, folder, tags, OS, or any loaded stack/container name contains
 * [query] (case-insensitive). A blank query matches everything.
 */
fun hostMatches(
    host: TermixHost,
    query: String,
    stacks: List<DockerStack> = emptyList(),
    containers: List<DockerContainer> = emptyList(),
): Boolean {
    val q = query.trim()
    if (q.isEmpty()) return true
    val fields = listOfNotNull(host.name, host.ip, host.hostname, host.folder, host.os, host.distro) +
        host.tags + stacks.map { it.name } + containers.map { it.displayName }
    return fields.any { it.contains(q, ignoreCase = true) }
}

/**
 * Flattens hosts > stacks > containers into visible rows. Containers that report a stack name but are
 * not listed inside the stack are still attached to it; containers without a matching stack are shown
 * directly under the host. Hosts not matching [query] are left out.
 */
fun flattenTree(
    hosts: List<TermixHost>,
    stacksByHost: Map<Long, List<DockerStack>>,
    containersByHost: Map<Long, List<DockerContainer>>,
    expanded: Set<String>,
    query: String = "",
    hostStatus: (TermixHost) -> HostStatus = { it.status },
): List<TreeRow> = treeRows(
    hosts = hosts,
    stacksByHost = stacksByHost,
    containersByHost = containersByHost,
    expanded = expanded,
    query = query,
    hostStatus = hostStatus,
)

/** The full Tree model: hosts with their real state text, plus the House and Media branches above them. */
@Suppress("LongParameterList", "CyclomaticComplexMethod", "LongMethod", "LoopWithTooManyJumpStatements")
fun treeRows(
    hosts: List<TermixHost>,
    stacksByHost: Map<Long, List<DockerStack>>,
    containersByHost: Map<Long, List<DockerContainer>>,
    expanded: Set<String>,
    query: String = "",
    hostStatus: (TermixHost) -> HostStatus = { it.status },
    hostMetrics: (Long) -> LiveHostMetrics? = { null },
    loadingHosts: Set<Long> = emptySet(),
    house: TreeHouseBranch? = null,
    media: TreeMediaBranch? = null,
): List<TreeRow> {
    val q = query.trim()
    fun hit(text: String): Boolean = q.isEmpty() || text.contains(q, ignoreCase = true)
    val rows = mutableListOf<TreeRow>()
    house?.let { branch ->
        val sub = branch.rooms.any { hit(it.name) }
        if (hit(HOUSE_LABEL) || sub) {
            val open = if (q.isEmpty()) HOUSE_KEY in expanded else sub
            rows += TreeRow(
                node = TreeNode.House(branch.summary, branch.rooms.size),
                depth = 0,
                expandable = branch.rooms.isNotEmpty(),
                expanded = open,
                stateText = branch.summary.orEmpty(),
                showChevron = branch.rooms.isNotEmpty(),
            )
            if (open) {
                branch.rooms.forEach { room ->
                    rows += TreeRow(
                        node = TreeNode.Room(room.id, room.name, room.summary),
                        depth = 1,
                        expandable = false,
                        expanded = false,
                        stateText = room.summary,
                    )
                }
            }
        }
    }
    media?.let { branch ->
        val sub = branch.sources.any { hit(it.name) }
        if (hit(MEDIA_LABEL) || sub) {
            val open = if (q.isEmpty()) MEDIA_KEY in expanded else sub
            rows += TreeRow(
                node = TreeNode.Media(branch.summary, branch.sources.size),
                depth = 0,
                expandable = branch.sources.isNotEmpty(),
                expanded = open,
                stateText = branch.summary.orEmpty(),
                showChevron = branch.sources.isNotEmpty(),
            )
            if (open) {
                branch.sources.forEach { source ->
                    rows += TreeRow(
                        node = TreeNode.MediaSource(source.choice, source.name, source.summary),
                        depth = 1,
                        expandable = false,
                        expanded = false,
                        stateText = source.summary,
                    )
                }
            }
        }
    }
    for (host in hosts) {
        val stacks = stacksByHost[host.id].orEmpty()
        val all = containersByHost[host.id].orEmpty()
        val stackMembers = stacks.associateWith { stack ->
            (stack.containers + all.filter { it.stackName == stack.name }).distinctBy { it.id }
        }
        val hostFieldsHit = q.isEmpty() || listOfNotNull(
            host.name, host.ip, host.hostname, host.folder, host.os, host.distro,
        ).any(::hit) || host.tags.any(::hit)
        val descendantHit = stackMembers.any { (stack, members) ->
            hit(stack.name) || members.any { hit(it.displayName) }
        } || all.any { hit(it.displayName) }
        if (!hostFieldsHit && !descendantHit) continue
        val status = hostStatus(host)
        val hostNode = TreeNode.Host(host, status)
        val hostOpen = if (q.isEmpty()) hostNode.key in expanded else descendantHit
        val loading = host.id in loadingHosts
        val summary = hostSummary(
            status = status,
            cpuPercent = hostMetrics(host.id)?.cpuPercent,
            diskPercent = hostMetrics(host.id)?.diskPercent,
        )
        val hasChildren = stacks.isNotEmpty() || all.isNotEmpty()
        val dockerLoaded = host.id in stacksByHost && host.id in containersByHost
        rows += TreeRow(
            node = hostNode,
            depth = 0,
            expandable = true,
            expanded = hostOpen,
            stateText = if (loading) "Checking" else summary,
            loading = loading,
            showChevron = hasChildren || !dockerLoaded,
        )
        if (!hostOpen) continue
        val stackNames = stacks.map { it.name }.toSet()
        for (stack in stacks) {
            val members = stackMembers.getValue(stack)
            val stackOpen = if (q.isEmpty()) {
                stackKey(host.id, stack.name) in expanded
            } else {
                members.any { hit(it.displayName) }
            }
            if (!q.isEmpty() && !hit(stack.name) && !stackOpen) continue
            val running = if (members.isEmpty()) stack.runningCount else members.count { it.isRunning }
            val total = if (members.isEmpty()) stack.serviceCount else members.size
            val stopped = (total - running).coerceAtLeast(0)
            val stackNode = TreeNode.Stack(
                hostId = host.id,
                hostName = host.displayName,
                name = stack.name,
                running = running,
                total = total,
            )
            rows += TreeRow(
                node = stackNode,
                depth = 1,
                expandable = members.isNotEmpty(),
                expanded = stackOpen,
                stateText = if (stopped > 0) "$stopped stopped" else "$running running",
                stateWarning = stopped > 0,
                showChevron = members.isNotEmpty(),
            )
            if (!stackOpen) continue
            members.forEach { container ->
                if (!q.isEmpty() && !hit(container.displayName) && !hit(stack.name)) return@forEach
                rows += containerRow(host, container, depth = 2, stateText = containerState(container))
            }
        }
        all.filter { it.stackName.isNullOrBlank() || it.stackName !in stackNames }
            .filter { q.isEmpty() || hit(it.displayName) }
            .forEach { rows += containerRow(host, it, depth = 1, stateText = containerState(it)) }
    }
    return rows
}

private fun containerState(container: DockerContainer): String = if (container.isRunning) "" else "Stopped"

/** Offers Wake for the hosts that [devices] or the build can wake, as the launch screen does. */
internal fun List<TreeRow>.withWakeFor(devices: List<WolDevice>): List<TreeRow> = map { row ->
    val node = row.node
    if (node is TreeNode.Host) {
        row.copy(node = node.copy(offersWake = offersWake(node.host, node.status, devices)))
    } else {
        row
    }
}

private fun containerRow(host: TermixHost, container: DockerContainer, depth: Int, stateText: String) = TreeRow(
    node = TreeNode.Container(host.id, host.displayName, container),
    depth = depth,
    expandable = false,
    expanded = false,
    stateText = stateText,
    stateWarning = stateText.isNotEmpty(),
)

/** Actions offered in a node's overflow menu. */
enum class NodeAction(val label: String) {
    TERMINAL("Terminal"),
    FILES("Files"),
    LOGS("Logs"),
    STREAM("Stream this PC"),
    METRICS("Metrics"),
    DESKTOP("Desktop"),
    WAKE("Wake"),
    START("Start"),
    UP("Start or update"),
    STOP("Stop"),
    RESTART("Restart"),
    PULL("Pull images"),
    REFRESH("Refresh"),
}

/** Streaming is offered on every host; the HELIX_STREAM_HOST_NAME host is the recommended (highlighted) one. */
fun isStreamHost(host: TermixHost): Boolean =
    SiteConfig.isRecommendedStreamHost(host.name, host.displayName)

fun actionsFor(node: TreeNode, desktopAvailable: Boolean = true): List<NodeAction> = when (node) {
    is TreeNode.Host -> buildList {
        add(NodeAction.TERMINAL)
        add(NodeAction.FILES)
        add(NodeAction.METRICS)
        add(NodeAction.STREAM)
        if (desktopAvailable && node.host.offersDesktop) add(NodeAction.DESKTOP)
        if (node.offersWake) add(NodeAction.WAKE)
        add(NodeAction.REFRESH)
    }
    is TreeNode.Stack -> listOf(
        NodeAction.UP, NodeAction.RESTART, NodeAction.PULL, NodeAction.STOP, NodeAction.REFRESH,
    )
    is TreeNode.Container ->
        if (node.container.isRunning) {
            listOf(NodeAction.TERMINAL, NodeAction.LOGS, NodeAction.RESTART, NodeAction.STOP)
        } else {
            listOf(NodeAction.LOGS, NodeAction.START)
        }
    is TreeNode.House, is TreeNode.Room, is TreeNode.Media, is TreeNode.MediaSource -> emptyList()
}

/** Menu label for [action] on [node]; the recommended stream host (HELIX_STREAM_HOST_NAME) is flagged. */
fun actionLabel(node: TreeNode, action: NodeAction): String = when {
    action == NodeAction.STREAM && node is TreeNode.Host && isStreamHost(node.host) -> "Stream this PC (recommended)"
    action == NodeAction.TERMINAL && node is TreeNode.Container -> "Console"
    action == NodeAction.STOP && node is TreeNode.Stack -> "Take down"
    action == NodeAction.RESTART && node is TreeNode.Stack -> "Restart all"
    action == NodeAction.REFRESH && node is TreeNode.Stack -> "Refresh"
    else -> action.label
}

/** Destructive actions (container stop, stack down) must be confirmed before they run. */
fun needsConfirmation(node: TreeNode, action: NodeAction): Boolean =
    action == NodeAction.STOP && (node is TreeNode.Container || node is TreeNode.Stack)

fun confirmationMessage(node: TreeNode): String = when (node) {
    is TreeNode.Stack -> "Run docker compose down for stack \"${node.label}\"? This stops and removes its containers."
    is TreeNode.Container -> "Stop container \"${node.label}\"?"
    is TreeNode.Host -> "Continue?"
    else -> "Continue?"
}

/** One banner occurrence. A fresh [id] is issued for every distinct emission, even when the payload is equal. */
@Immutable
data class BannerEvent<T>(val id: Long, val value: T)

/**
 * Tracks emissions by identity, so an identical repeated result (a new object that equals the old one)
 * still yields a new, dismissible event instead of staying hidden behind an equality check.
 */
class BannerTracker<T : Any> {
    private var counter = 0L
    private var current: BannerEvent<T>? = null

    fun observe(value: T?): BannerEvent<T>? {
        if (value == null) {
            current = null
            return null
        }
        val existing = current
        if (existing != null && existing.value === value) return existing
        val next = BannerEvent(++counter, value)
        current = next
        return next
    }
}

/**
 * Merges an incoming error message into the current one so the same failure posted twice (a generic
 * repository error plus a per-action message wrapping it) is shown once, preferring the contextual text.
 */
fun mergeMessage(current: String?, incoming: String): String = when {
    current == null -> incoming
    current.contains(incoming) -> current
    else -> incoming
}
