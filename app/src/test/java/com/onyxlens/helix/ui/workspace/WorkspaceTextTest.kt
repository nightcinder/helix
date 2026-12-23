package com.onyxlens.helix.ui.workspace

import com.onyxlens.helix.core.model.DockerContainer
import com.onyxlens.helix.core.model.DockerStack
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.SftpEntry
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.model.TextLock
import com.onyxlens.helix.ui.state.ActionPhase
import com.onyxlens.helix.ui.state.EditorStatus
import com.onyxlens.helix.ui.state.RowAction
import com.onyxlens.helix.ui.state.RowVerb
import com.onyxlens.helix.ui.state.WorkspacePage
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceTextTest {

    private val up = DockerContainer(id = "1", name = "/loki", state = "running", stackName = "logs")
    private val stopped = DockerContainer(id = "2", name = "grafana", state = "exited", stackName = "logs")

    @Test
    fun `the rail says the one thing that matters about a host`() {
        assertEquals("Disk 94%", hostSummary(HostStatus.ONLINE, 22.0, 94.2))
        assertEquals("8% load", hostSummary(HostStatus.ONLINE, 8.9, 40.0))
        assertEquals("Online", hostSummary(HostStatus.ONLINE, null, null))
        assertEquals("Asleep", hostSummary(HostStatus.SLEEPING, 8.0, 99.0))
        assertEquals("Offline", hostSummary(HostStatus.OFFLINE, null, null))
        assertEquals("Checking", hostSummary(HostStatus.UNKNOWN, null, null))
    }

    @Test
    fun `open alerts are a warning and none is not`() {
        assertEquals(Line("2 open", Tone.WARNING), alertSummary(2))
        assertEquals(Line("All clear"), alertSummary(0))
    }

    @Test
    fun `uptime uses the largest unit`() {
        assertEquals("Up 5 days", uptimeLabel(5 * 86_400L + 7_200))
        assertEquals("Up 1 hour", uptimeLabel(3_700))
        assertEquals("Up 1 minute", uptimeLabel(20))
        assertNull(uptimeLabel(null))
        assertNull(uptimeLabel(0))
    }

    @Test
    fun `a file time reads the same in seconds and milliseconds`() {
        val now = 1_700_000_000_000L
        val threeHoursAgo = now - 3 * 3_600_000L
        assertEquals("3 hours ago", modifiedLabel(threeHoursAgo, now))
        assertEquals("3 hours ago", modifiedLabel(threeHoursAgo / 1000, now))
        assertEquals("Just now", modifiedLabel(now, now))
        assertEquals("15 Oct 2023", modifiedLabel(now - 30 * 86_400_000L, now, ZoneOffset.UTC))
        assertNull(modifiedLabel(null, now))
    }

    @Test
    fun `traffic is in units a person reads`() {
        assertEquals("1.2 MB/s", rateLabel(1_200_000))
        assertEquals("340 KB/s", rateLabel(340_000))
        assertNull(rateLabel(null))
    }

    @Test
    fun `only Windows machines offer to stream`() {
        assertTrue(canStreamFrom(TermixHost(id = 1, name = "desk", os = "Windows 11")))
        assertFalse(canStreamFrom(TermixHost(id = 2, name = "nas", os = "linux")))
    }

    @Test
    fun `containers without a stack come last, in their own group`() {
        val loose = DockerContainer(id = "3", name = "dozzle", state = "running")
        val groups = stackGroups(listOf(DockerStack(name = "logs", containers = listOf(up))), listOf(up, loose))
        assertEquals(listOf("logs", STANDALONE), groups.map { it.name })
        assertEquals(listOf(loose), groups.last().containers)
        assertEquals(1, stackGroups(listOf(DockerStack(name = "logs")), listOf(up)).size)
    }

    @Test
    fun `a stack counts what is stopped before what runs`() {
        val half = DockerStack(name = "logs", containers = listOf(up, stopped))
        assertEquals(Line("1 stopped", Tone.WARNING), stackLine(half))
        assertEquals(Line("1 running"), stackLine(DockerStack(name = "logs", containers = listOf(up))))
        assertEquals(Line("5 running"), stackLine(DockerStack(name = "media", serviceCount = 5, runningCount = 5)))
        assertEquals(Line("Empty"), stackLine(DockerStack(name = "none")))
        assertTrue(DockerStack(name = "logs", containers = listOf(stopped)).allDown())
    }

    @Test
    fun `a container says what is happening to it`() {
        fun line(container: DockerContainer, verb: RowVerb, phase: ActionPhase) =
            containerLine(container, RowAction(verb, phase))
        assertEquals(Line("loki"), containerLine(up, null))
        assertEquals(Line("grafana", Tone.WARNING), containerLine(stopped, null))
        assertEquals(Line("grafana, starting", Tone.WARNING), line(stopped, RowVerb.START, ActionPhase.BUSY))
        assertEquals(Line("loki, running again"), line(up, RowVerb.RESTART, ActionPhase.DONE))
        assertEquals(Line("grafana did not start", Tone.ERROR), line(stopped, RowVerb.START, ActionPhase.FAILED))
        // Docker accepted the start, but the container is not running: do not say that it is.
        assertEquals(Line("grafana", Tone.WARNING), line(stopped, RowVerb.START, ActionPhase.DONE))
    }

    @Test
    fun `only the pressed stack button changes its label`() {
        val pulling = RowAction(RowVerb.PULL, ActionPhase.BUSY)
        assertEquals("Pulling", stackButtonLabel(RowVerb.PULL, pulling))
        assertEquals("Restart", stackButtonLabel(RowVerb.RESTART, pulling))
        assertEquals("Up to date", stackButtonLabel(RowVerb.PULL, pulling.copy(phase = ActionPhase.DONE)))
        assertEquals("Pull", stackButtonLabel(RowVerb.PULL, pulling.copy(phase = ActionPhase.FAILED)))
        assertEquals("Take down", stackButtonLabel(RowVerb.TAKE_DOWN, null))
    }

    @Test
    fun `the editor always says where the text stands`() {
        val clean = WorkspacePage.Editor(1, WorkspacePage.Target.Compose("core"), savedText = "a", draft = "a")
        assertEquals("No changes", editorLine(clean).text)
        assertEquals("Not saved yet", editorLine(clean.copy(draft = "b")).text)
        assertEquals("Saved and applied to core", editorLine(clean.copy(status = EditorStatus.Applied)).text)
        assertEquals("Discard your changes?", editorLine(clean.copy(draft = "b", askDiscard = true)).text)
        val failed = clean.copy(status = EditorStatus.Failed("Not saved. full"))
        assertEquals(Line("Not saved. full", Tone.ERROR), editorLine(failed))
        val file = WorkspacePage.Target.File(SftpEntry(name = "big.log"))
        val cut = WorkspacePage.Editor(1, file, "a", "a", locked = TextLock.CUT_SHORT)
        assertEquals(Tone.WARNING, editorLine(cut).tone)
        assertNotEquals(editorLine(cut), editorLine(cut.copy(locked = TextLock.NOT_TEXT)))
    }

    @Test
    fun `up one folder stops at the root`() {
        assertEquals("/srv", parentPath("/srv/media"))
        assertEquals("/", parentPath("/srv/"))
        assertEquals("/", parentPath("/"))
    }
}
