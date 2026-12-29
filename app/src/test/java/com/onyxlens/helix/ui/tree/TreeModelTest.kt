package com.onyxlens.helix.ui.tree

import com.onyxlens.helix.TestSite
import com.onyxlens.helix.core.model.DockerContainer
import com.onyxlens.helix.core.model.DockerStack
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.model.WolDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TreeModelTest {

    init {
        TestSite.apply()
    }


    private val core = TermixHost(id = 1, name = "core", ip = "192.0.2.1")
    private val desktop = TermixHost(id = 2, name = "desktop", ip = "192.0.2.2")
    private val workstation = TermixHost(id = 3, name = "workstation", ip = "192.0.2.3", macAddress = "aa:bb")

    private fun c(id: String, name: String, stack: String?, state: String = "running") =
        DockerContainer(id = id, name = name, image = "img", state = state, stackName = stack)

    private val web = c("c1", "web", "media")
    private val db = c("c2", "db", "media")
    private val loose = c("c3", "loose", null, state = "exited")

    private val stacks = mapOf(1L to listOf(DockerStack(name = "media", serviceCount = 2, runningCount = 2, containers = listOf(web))))
    private val containers = mapOf(1L to listOf(web, db, loose))

    @Test
    fun collapsedHostsShowOnlyHostRows() {
        val rows = flattenTree(listOf(core, desktop), stacks, containers, emptySet())
        assertEquals(listOf("h:1", "h:2"), rows.map { it.node.key })
        assertTrue(rows.all { it.depth == 0 && it.expandable })
    }

    @Test
    fun expandedHostListsStacksThenStandaloneContainers() {
        val rows = flattenTree(listOf(core), stacks, containers, setOf("h:1"))
        assertEquals(listOf("h:1", "s:1:media", "c:1:c3"), rows.map { it.node.key })
        assertEquals(listOf(0, 1, 1), rows.map { it.depth })
    }

    @Test
    fun expandedStackMergesListedAndReportedContainersWithoutDuplicates() {
        val rows = flattenTree(listOf(core), stacks, containers, setOf("h:1", "s:1:media"))
        assertEquals(listOf("h:1", "s:1:media", "c:1:c1", "c:1:c2", "c:1:c3"), rows.map { it.node.key })
        val stack = rows[1].node as TreeNode.Stack
        assertEquals(2, stack.running)
        assertEquals(2, stack.total)
        assertEquals(2, rows[2].depth)
    }

    @Test
    fun containerWithUnknownStackFallsBackToHostLevel() {
        val orphan = c("c9", "orphan", "gone")
        val rows = flattenTree(listOf(core), emptyMap(), mapOf(1L to listOf(orphan)), setOf("h:1"))
        assertEquals(listOf("h:1", "c:1:c9"), rows.map { it.node.key })
    }

    @Test
    fun hostChevronShowsUntilItsChildrenAreKnownAbsent() {
        fun hostRow(
            stacksByHost: Map<Long, List<DockerStack>> = emptyMap(),
            containersByHost: Map<Long, List<DockerContainer>> = emptyMap(),
            loadingHosts: Set<Long> = emptySet(),
        ): TreeRow = treeRows(
            hosts = listOf(core),
            stacksByHost = stacksByHost,
            containersByHost = containersByHost,
            expanded = emptySet(),
            loadingHosts = loadingHosts,
        ).single()

        // Not read yet, or being read: a host can still load children, so it keeps its chevron and Expand line.
        assertTrue(hostRow().showChevron)
        assertTrue(hostRow(loadingHosts = setOf(core.id)).showChevron)
        // Read and empty: children are confirmed absent.
        assertFalse(
            hostRow(
                emptyMap<Long, List<DockerStack>>() + (core.id to emptyList()),
                emptyMap<Long, List<DockerContainer>>() + (core.id to emptyList()),
            ).showChevron,
        )
        // Loaded children keep the chevron.
        assertTrue(hostRow(stacks, containers).showChevron)
    }

    @Test
    fun hostStatusIsResolvedByCallback() {
        val rows = flattenTree(listOf(core), emptyMap(), emptyMap(), emptySet()) { HostStatus.OFFLINE }
        assertEquals(HostStatus.OFFLINE, (rows.single().node as TreeNode.Host).status)
    }

    @Test
    fun hostActionsDependOnHost() {
        val desktopActions = actionsFor(TreeNode.Host(desktop, HostStatus.ONLINE))
        assertTrue(NodeAction.STREAM in desktopActions)
        assertFalse(NodeAction.WAKE in desktopActions)

        val coreActions = actionsFor(TreeNode.Host(core, HostStatus.ONLINE))
        // Stream is offered on every host; desktop is only highlighted.
        assertTrue(NodeAction.STREAM in coreActions)
    }

    /** Wake is offered where the launch screen offers it: for a host that is down and that something can wake. */
    @Test
    fun wakeIsOnlyOfferedWhereItCanWork() {
        val box = TermixHost(id = 4, name = "box", ip = "192.0.2.4")
        val devices = listOf(WolDevice(id = 9, hostId = box.id))
        for (status in HostStatus.entries) {
            val down = status in setOf(HostStatus.OFFLINE, HostStatus.SLEEPING)
            val seen = mapOf(
                "its own address" to offered(workstation, status, emptyList()),
                "a device in Termix" to offered(box, status, devices),
                "no way" to offered(box.copy(id = 5), status, devices),
            )
            val expected = mapOf("its own address" to down, "a device in Termix" to down, "no way" to false)
            assertEquals(status.name, expected, seen)
        }
    }

    private fun offered(host: TermixHost, status: HostStatus, devices: List<WolDevice>): Boolean {
        val rows = flattenTree(listOf(host), emptyMap(), emptyMap(), emptySet()) { status }.withWakeFor(devices)
        return NodeAction.WAKE in actionsFor(rows.single().node)
    }

    @Test
    fun containerActionsDependOnRunState() {
        val running = actionsFor(TreeNode.Container(1, "core", web))
        assertTrue(NodeAction.TERMINAL in running && NodeAction.RESTART in running && NodeAction.STOP in running)
        assertFalse(NodeAction.START in running)

        val stopped = actionsFor(TreeNode.Container(1, "core", loose))
        assertEquals(listOf(NodeAction.LOGS, NodeAction.START), stopped)
    }
}
