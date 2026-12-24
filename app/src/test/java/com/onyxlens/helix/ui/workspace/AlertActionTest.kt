package com.onyxlens.helix.ui.workspace

import com.onyxlens.helix.core.model.AlertSeverity
import com.onyxlens.helix.core.model.AlertSource
import com.onyxlens.helix.core.model.DockerContainer
import com.onyxlens.helix.core.model.MonitoringAlert
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.ui.state.ActionPhase
import com.onyxlens.helix.ui.state.RowAction
import com.onyxlens.helix.ui.state.RowVerb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertActionTest {

    private val core = TermixHost(id = 1L, name = "core", enableTerminal = true)
    private val grafana = container("grafana", running = false)
    private val pressed = mutableListOf<String>()

    private fun container(name: String, running: Boolean, stack: String? = null) =
        DockerContainer(id = "id-$name", name = name, state = if (running) "running" else "exited", stackName = stack)

    private fun down(monitor: String, source: AlertSource = AlertSource.UPTIME_KUMA, state: String = "down") =
        MonitoringAlert(
            id = monitor,
            source = source,
            severity = AlertSeverity.CRITICAL,
            title = "$monitor is down",
            summary = "",
            state = state,
        )

    private fun action(container: DockerContainer?, last: RowAction? = null, host: TermixHost? = core) =
        workspaceAction(
            host = host,
            container = container,
            last = last,
            open = { pressed += "open ${it.name}" },
            start = { on, what -> pressed += "start ${what.name} on ${on.name}" },
        )

    @Test
    fun `the container of a monitor is the one with its name`() {
        val names = listOf(grafana, container("loki", running = true))
        assertEquals(grafana, containerOf(down("Grafana"), names))

        val composed = container("monitoring-uptime-kuma-1", running = false, stack = "monitoring")
        assertEquals(composed, containerOf(down("Uptime Kuma"), names + composed))
    }

    @Test
    fun `without one clear match there is no container`() {
        assertNull("none", containerOf(down("Plex"), listOf(grafana)))
        assertNull("part of a name", containerOf(down("Graf"), listOf(grafana)))
        val second = container("monitoring-grafana-1", running = true, stack = "monitoring")
        assertNull("two", containerOf(down("Grafana"), listOf(grafana, second)))
        assertNull("no name", containerOf(down("..."), listOf(container("---", running = false))))
        assertNull("not a monitor", containerOf(down("Grafana", AlertSource.GRAFANA), listOf(grafana)))
        assertNull("in maintenance", containerOf(down("Grafana", state = "maintenance"), listOf(grafana)))
    }

    @Test
    fun `a stopped container starts, anything else opens the host`() {
        action(grafana)!!.let {
            assertEquals("Start", it.label)
            it.run()
        }
        listOf(null, container("grafana", running = true)).forEach { container ->
            action(container)!!.let {
                assertEquals("Open", it.label)
                it.run()
            }
        }
        assertEquals(listOf("start grafana on core", "open core", "open core"), pressed)
        assertNull("no known host", action(null, host = null))
    }

    @Test
    fun `the row says what came of a start`() {
        assertTrue(action(grafana, RowAction(RowVerb.START, ActionPhase.BUSY))!!.busy)

        val failed = action(grafana, RowAction(RowVerb.START, ActionPhase.FAILED, "Port in use"))!!
        assertEquals("Try again", failed.label)
        assertEquals(Line("grafana did not start. Port in use", Tone.ERROR), failed.note)
        failed.run()
        assertEquals(listOf("start grafana on core"), pressed)

        val unseen = action(grafana, RowAction(RowVerb.START, ActionPhase.UNSEEN))!!
        assertEquals("Try again", unseen.label)
        assertEquals(Line("grafana is not seen running after the start", Tone.WARNING), unseen.note)

        val stopFailed = action(grafana, RowAction(RowVerb.STOP, ActionPhase.FAILED, "No answer"))!!
        assertEquals("the button starts, so it says so", "Start", stopFailed.label)
        assertNull(stopFailed.note)
        assertTrue(action(grafana, RowAction(RowVerb.STOP, ActionPhase.BUSY))!!.busy)

        val restartFailed = action(grafana, RowAction(RowVerb.RESTART, ActionPhase.FAILED, "Port in use"))!!
        assertEquals("Start", restartFailed.label)
        assertEquals(Line("grafana did not restart. Port in use", Tone.ERROR), restartFailed.note)

        // Crashed some time after a start that went well.
        val crashed = action(grafana.copy(status = "Exited (1) 5 seconds ago"))!!
        assertEquals("Start", crashed.label)
        assertEquals(Line("grafana: Exited (1)"), crashed.note)
        listOf("Exited (1) About a minute ago", "Exited (1) Less than a second ago").forEach {
            assertEquals(it, crashed.note, action(grafana.copy(status = it))!!.note)
        }
        assertEquals(Line("grafana: Created"), action(grafana.copy(status = "Created"))!!.note)

        val started = action(container("grafana", running = true), RowAction(RowVerb.START, ActionPhase.DONE))!!
        assertEquals("Open", started.label)
        assertEquals(Line("grafana, running again"), started.note)
    }

    @Test
    fun `the tree offers a terminal only where there is one`() {
        terminalAction(core) { pressed += it.name }!!.run()
        assertEquals(listOf("core"), pressed)
        assertNull(terminalAction(core.copy(enableTerminal = false)) {})
        assertNull(terminalAction(null) {})
    }
}
