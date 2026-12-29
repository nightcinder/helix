package com.onyxlens.helix.ui.tree

import com.onyxlens.helix.core.model.DockerContainer
import com.onyxlens.helix.core.model.DockerStack
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.LiveHostMetrics
import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.ui.cockpit.MediaChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Tree model's one-line state text, branches, search and action labels. */
class TreeRedesignModelTest {
    private val core = TermixHost(id = 1L, name = "core", ip = "192.0.2.10", tags = listOf("docker"))
    private val desktop = TermixHost(id = 2L, name = "desktop", ip = "192.0.2.20", tags = listOf("desktop"))
    private val stack = DockerStack(name = "media", serviceCount = 2, runningCount = 2)
    private val web = DockerContainer(id = "c1", name = "web", state = "running", stackName = "media")
    private val db = DockerContainer(id = "c2", name = "db", state = "exited", stackName = "media")

    private fun hostRows(
        host: TermixHost = core,
        status: HostStatus = HostStatus.ONLINE,
        metrics: LiveHostMetrics? = null,
        loading: Set<Long> = emptySet(),
    ): List<TreeRow> = treeRows(
        hosts = listOf(host),
        stacksByHost = emptyMap(),
        containersByHost = emptyMap(),
        expanded = emptySet(),
        hostStatus = { status },
        hostMetrics = { metrics },
        loadingHosts = loading,
    )

    @Test
    fun hostRow_showsTheSharedHostSummary_andCheckingWhileLoading() {
        assertEquals("Online", hostRows().single().stateText)
        assertEquals(
            "8% load",
            hostRows(metrics = LiveHostMetrics(cpuPercent = 8.0, diskPercent = 40.0)).single().stateText,
        )
        assertEquals(
            "Disk 94%",
            hostRows(metrics = LiveHostMetrics(cpuPercent = 5.0, diskPercent = 94.0)).single().stateText,
        )
        assertEquals("Asleep", hostRows(status = HostStatus.SLEEPING).single().stateText)
        assertEquals("Offline", hostRows(status = HostStatus.OFFLINE).single().stateText)
        assertEquals("Not healthy", hostRows(status = HostStatus.DEGRADED).single().stateText)
        assertEquals("Checking", hostRows(status = HostStatus.UNKNOWN).single().stateText)
        val loading = hostRows(metrics = LiveHostMetrics(cpuPercent = 8.0), loading = setOf(core.id)).single()
        assertEquals("Checking", loading.stateText)
        assertTrue(loading.loading)
    }

    @Test
    fun stackAndContainerRows_showCountsStoppedAndWarningColour() {
        val rows = treeRows(
            hosts = listOf(core),
            stacksByHost = mapOf(core.id to listOf(stack)),
            containersByHost = mapOf(core.id to listOf(web, db)),
            expanded = setOf(hostKey(core.id), stackKey(core.id, "media")),
        )
        val stackRow = rows.first { it.node is TreeNode.Stack }
        assertEquals("1 stopped", stackRow.stateText)
        assertTrue(stackRow.stateWarning)
        val webRow = rows.first { it.node.label == "web" }
        assertEquals("", webRow.stateText)
        assertFalse(webRow.stateWarning)
        val dbRow = rows.first { it.node.label == "db" }
        assertEquals("Stopped", dbRow.stateText)
        assertTrue(dbRow.stateWarning)

        val allRunning = treeRows(
            hosts = listOf(core),
            stacksByHost = mapOf(core.id to listOf(stack.copy(runningCount = 2))),
            containersByHost = mapOf(core.id to listOf(web.copy(id = "c3"))),
            expanded = setOf(hostKey(core.id)),
        ).first { it.node is TreeNode.Stack }
        assertEquals("1 running", allRunning.stateText)
        assertFalse(allRunning.stateWarning)
    }

    @Test
    fun houseAndMediaRows_sitAboveHosts_withTheirRealLinesAndChildren() {
        val house = TreeHouseBranch(
            summary = "5 lights on",
            rooms = listOf(
                TreeHouseRoom("living", "Living room", "2 lights on"),
                TreeHouseRoom("den", "Den", "1 light on"),
            ),
        )
        val media = TreeMediaBranch(
            summary = "Low Tide",
            sources = listOf(
                TreeMediaSource(MediaChoice.PLEZY, "Plezy", "Movies and shows"),
                TreeMediaSource(MediaChoice.SPOTIFY, "Spotify", "Low Tide"),
            ),
        )
        val collapsed = treeRows(
            hosts = listOf(core), stacksByHost = emptyMap(), containersByHost = emptyMap(),
            expanded = emptySet(), house = house, media = media,
        )
        assertEquals(listOf(HOUSE_KEY, MEDIA_KEY, hostKey(core.id)), collapsed.map { it.node.key })
        assertEquals("5 lights on", collapsed[0].stateText)
        assertEquals(2, collapsed[0].node.let { (it as TreeNode.House).roomCount })
        assertEquals("Low Tide", collapsed[1].stateText)
        assertEquals(2, collapsed[1].node.let { (it as TreeNode.Media).sourceCount })

        val open = treeRows(
            hosts = listOf(core), stacksByHost = emptyMap(), containersByHost = emptyMap(),
            expanded = setOf(HOUSE_KEY, MEDIA_KEY), house = house, media = media,
        )
        assertEquals(
            listOf(
                HOUSE_KEY, "$HOUSE_KEY:living", "$HOUSE_KEY:den",
                MEDIA_KEY, "$MEDIA_KEY:PLEZY", "$MEDIA_KEY:SPOTIFY", hostKey(core.id),
            ),
            open.map { it.node.key },
        )
        assertEquals("2 lights on", open[1].stateText)
        assertEquals("Movies and shows", open[4].stateText)
        assertEquals("Low Tide", open[5].stateText)
    }

    @Test
    fun houseAndMedia_withNothingToShow_keepTheirStateLine_andHaveNoChevron() {
        val rows = treeRows(
            hosts = listOf(core), stacksByHost = emptyMap(), containersByHost = emptyMap(),
            expanded = emptySet(),
            house = TreeHouseBranch("not connected", emptyList()),
            media = TreeMediaBranch("unavailable", emptyList()),
        )
        val house = rows[0]
        val media = rows[1]
        assertEquals("not connected", house.stateText)
        assertFalse(house.expandable)
        assertFalse(house.showChevron)
        assertEquals("unavailable", media.stateText)
        assertFalse(media.expandable)
        assertFalse(media.showChevron)
    }

    @Test
    fun search_matchesLoadedContainersAndAutoExpands_butNotUnloadedHosts() {
        val stacks = mapOf(core.id to listOf(stack))
        val containers = mapOf(core.id to listOf(web, db))
        fun keys(q: String) = treeRows(
            listOf(core, desktop), stacks, containers, emptySet(), query = q,
        ).map { it.node.key }

        assertEquals(listOf("h:1", "s:1:media", "c:1:c1"), keys("web"))
        assertEquals(listOf("h:1", "s:1:media", "c:1:c2"), keys("db"))
        assertEquals(listOf("h:1", "s:1:media"), keys("media"))
        assertEquals(listOf("h:1"), keys("192.0.2.10"))
        assertEquals(listOf("h:1"), keys("docker"))
        assertTrue("unloaded desktop is not matched by a loaded container", keys("web").none { it == "h:2" })
        assertTrue(keys("nothing at all").isEmpty())
    }

    @Test
    fun search_matchesHouseRoomsAndMediaEntries_andAutoExpandsThem() {
        val house = TreeHouseBranch(
            "5 lights on",
            listOf(TreeHouseRoom("living", "Living room", "2 lights on"), TreeHouseRoom("den", "Den", "Off")),
        )
        val media = TreeMediaBranch(
            "Low Tide",
            listOf(
                TreeMediaSource(MediaChoice.PLEZY, "Plezy", "Movies and shows"),
                TreeMediaSource(MediaChoice.SPOTIFY, "Spotify", "Low Tide"),
            ),
        )
        fun keys(q: String) = treeRows(
            listOf(core), emptyMap(), emptyMap(), emptySet(), query = q, house = house, media = media,
        ).map { it.node.key }

        assertEquals(listOf(HOUSE_KEY, "$HOUSE_KEY:living", "$HOUSE_KEY:den"), keys("living"))
        assertEquals(listOf(HOUSE_KEY), keys("house"))
        assertEquals(listOf(MEDIA_KEY, "$MEDIA_KEY:PLEZY", "$MEDIA_KEY:SPOTIFY"), keys("plezy"))
        assertEquals(listOf(MEDIA_KEY, "$MEDIA_KEY:PLEZY", "$MEDIA_KEY:SPOTIFY"), keys("spotify"))
        assertTrue("a summary line is not a search key", keys("low tide").isEmpty())
    }

    @Test
    fun freshStreamStateHasNoLine_butARealEndedSessionStillSaysEnded() {
        assertNull(streamStateLine(StreamConnectionState()))
        assertNull(streamStateLine(StreamConnectionState(status = StreamConnectionStatus.Disconnected)))
        assertEquals(
            "Ended",
            streamStateLine(
                StreamConnectionState(status = StreamConnectionStatus.Disconnected, targetHostIp = core.ip),
            ),
        )
        assertEquals(
            "Ended",
            streamStateLine(
                StreamConnectionState(
                    status = StreamConnectionStatus.Disconnected,
                    errorMessage = "The host ended the stream",
                    session = StreamConfig(hostIp = core.ip, hostName = core.name, start = 1),
                ),
            ),
        )
        assertEquals("Ended", streamStateLine(StreamConnectionState(status = StreamConnectionStatus.Error)))
        assertEquals("Not paired", streamStateLine(StreamConnectionState(status = StreamConnectionStatus.NotPaired)))
    }

    @Test
    fun houseAndMediaRows_haveNoRowMenuActions() {
        assertTrue(actionsFor(TreeNode.House("5 lights on", 2)).isEmpty())
        assertTrue(actionsFor(TreeNode.Room("living", "Living room", "2 lights on")).isEmpty())
        assertTrue(actionsFor(TreeNode.Media("Low Tide", 3)).isEmpty())
        assertTrue(actionsFor(TreeNode.MediaSource(MediaChoice.PLEZY, "Plezy", "Movies and shows")).isEmpty())
    }

    @Test
    fun actionLabels_followTheDrawnNames() {
        val hostNode = TreeNode.Host(core, HostStatus.ONLINE, offersWake = true)
        val hostActions = actionsFor(hostNode, desktopAvailable = true)
        assertEquals(
            listOf(
                NodeAction.TERMINAL, NodeAction.FILES, NodeAction.METRICS, NodeAction.STREAM,
                NodeAction.WAKE, NodeAction.REFRESH,
            ),
            hostActions,
        )
        assertEquals("Terminal", actionLabel(hostNode, NodeAction.TERMINAL))
        assertEquals("Files", actionLabel(hostNode, NodeAction.FILES))
        assertEquals("Metrics", actionLabel(hostNode, NodeAction.METRICS))
        assertEquals("Stream this PC", actionLabel(hostNode, NodeAction.STREAM))
        assertEquals("Wake", actionLabel(hostNode, NodeAction.WAKE))
        val stackNode = TreeNode.Stack(core.id, core.name, stack.name, 1, 2)
        val stackActions = actionsFor(stackNode)
        assertEquals(
            listOf(NodeAction.UP, NodeAction.RESTART, NodeAction.PULL, NodeAction.STOP, NodeAction.REFRESH),
            stackActions,
        )
        assertEquals("Start or update", actionLabel(stackNode, NodeAction.UP))
        assertEquals("Restart all", actionLabel(stackNode, NodeAction.RESTART))
        assertEquals("Pull images", actionLabel(stackNode, NodeAction.PULL))
        assertEquals("Take down", actionLabel(stackNode, NodeAction.STOP))
        val containerNode = TreeNode.Container(core.id, core.name, web)
        assertEquals(
            listOf(NodeAction.TERMINAL, NodeAction.LOGS, NodeAction.RESTART, NodeAction.STOP),
            actionsFor(containerNode),
        )
        assertEquals("Console", actionLabel(containerNode, NodeAction.TERMINAL))
        assertEquals("Logs", actionLabel(containerNode, NodeAction.LOGS))
        assertEquals("Restart", actionLabel(containerNode, NodeAction.RESTART))
        assertEquals("Stop", actionLabel(containerNode, NodeAction.STOP))
        val stopped = TreeNode.Container(core.id, core.name, db)
        assertEquals(listOf(NodeAction.LOGS, NodeAction.START), actionsFor(stopped))
        assertEquals("Logs", actionLabel(stopped, NodeAction.LOGS))
        assertEquals("Start", actionLabel(stopped, NodeAction.START))
    }
}
