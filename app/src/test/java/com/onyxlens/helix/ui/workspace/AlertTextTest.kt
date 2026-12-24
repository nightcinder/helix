package com.onyxlens.helix.ui.workspace

import com.onyxlens.helix.core.model.AlertSeverity
import com.onyxlens.helix.core.model.AlertSource
import com.onyxlens.helix.core.model.MonitoringAlert
import com.onyxlens.helix.core.model.MonitoringSnapshot
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.ui.state.MonitoringUiState
import org.junit.Assert.assertEquals
import org.junit.Test

class AlertTextTest {

    private val alert = MonitoringAlert(
        id = "a",
        source = AlertSource.GRAFANA,
        severity = AlertSeverity.CRITICAL,
        title = "Disk almost full",
        summary = "94% used",
    )

    private fun state(
        silent: Set<AlertSource> = emptySet(),
        notSetUp: Set<AlertSource> = emptySet(),
        alerts: List<MonitoringAlert> = emptyList(),
        inPart: Set<AlertSource> = emptySet(),
        loaded: Boolean = true,
    ) = MonitoringUiState(
        MonitoringSnapshot(
            alerts = alerts,
            sourceErrors = silent.associateWith { "HTTP 503" },
            sourcesInPart = inPart,
            sourcesNotSetUp = notSetUp,
            lastUpdatedEpochMs = if (loaded) 1L else null,
        ),
    )

    @Test
    fun `the rail says all clear only after every source answered`() {
        assertEquals(Line("All clear"), alertSummary(state()))
        assertEquals(Line("Checking"), alertSummary(state(loaded = false)))
        assertEquals(Line("Not all checked", Tone.WARNING), alertSummary(state(silent = setOf(AlertSource.DIUN))))
        assertEquals(Line("Not set up"), alertSummary(state(notSetUp = AlertSource.entries.toSet())))
        assertEquals(Line("Not set up"), alertSummary(state(notSetUp = AlertSource.entries.toSet() - AlertSource.DIUN)))
        assertEquals(Line("1 open", Tone.WARNING), alertSummary(state(alerts = listOf(alert))))
        assertEquals(
            "a newer image is not an alert",
            Line("All clear"),
            alertSummary(state(alerts = listOf(alert.copy(source = AlertSource.DIUN)))),
        )
    }

    @Test
    fun `one line says which sources answered`() {
        val all = AlertSource.entries.toSet()
        assertEquals(
            Line("Grafana, Uptime Kuma, Diun and Prometheus all answered."),
            sourcesLine(state()),
        )
        assertEquals(
            Line("Uptime Kuma did not answer. The other three did.", Tone.WARNING),
            sourcesLine(state(silent = setOf(AlertSource.UPTIME_KUMA))),
        )
        assertEquals(
            Line("Uptime Kuma and Prometheus did not answer. The other two did.", Tone.WARNING),
            sourcesLine(state(silent = setOf(AlertSource.PROMETHEUS, AlertSource.UPTIME_KUMA))),
        )
        assertEquals(
            Line("Grafana did not answer. The other one did.", Tone.WARNING),
            sourcesLine(state(setOf(AlertSource.GRAFANA), setOf(AlertSource.DIUN, AlertSource.UPTIME_KUMA))),
        )
        assertEquals(
            Line("Grafana did not answer.", Tone.WARNING),
            sourcesLine(state(setOf(AlertSource.GRAFANA), all - AlertSource.GRAFANA)),
        )
        assertEquals(Line("Grafana answered."), sourcesLine(state(notSetUp = all - AlertSource.GRAFANA)))
        assertEquals(
            Line("Grafana and Diun both answered."),
            sourcesLine(state(notSetUp = setOf(AlertSource.UPTIME_KUMA, AlertSource.PROMETHEUS))),
        )
        assertEquals(
            Line("No alert source is set up. Add Prometheus or Grafana in Settings."),
            sourcesLine(state(notSetUp = all)),
        )
        assertEquals(
            Line("Diun answered, but it only finds newer images. Add Prometheus or Grafana in Settings."),
            sourcesLine(state(notSetUp = all - AlertSource.DIUN)),
        )
        assertEquals(
            Line("Diun did not answer.", Tone.WARNING),
            sourcesLine(state(silent = setOf(AlertSource.DIUN), notSetUp = all - AlertSource.DIUN)),
        )
        assertEquals(
            Line("Grafana answered only in part. The other three answered in full.", Tone.WARNING),
            sourcesLine(state(setOf(AlertSource.GRAFANA), inPart = setOf(AlertSource.GRAFANA))),
        )
        assertEquals(
            Line(
                "Uptime Kuma and Prometheus did not answer. Grafana answered only in part. " +
                    "The other one answered in full.",
                Tone.WARNING,
            ),
            sourcesLine(
                state(
                    silent = all - AlertSource.DIUN,
                    alerts = listOf(alert.copy(source = AlertSource.GRAFANA)),
                    inPart = setOf(AlertSource.GRAFANA),
                ),
            ),
        )
    }

    @Test
    fun `an empty list says nothing is wrong only when that is known`() {
        assertEquals("Nothing is wrong.", noAlertsText(state()))
        assertEquals("No alerts from the sources that answered.", noAlertsText(state(setOf(AlertSource.DIUN))))
        assertEquals(
            "Helix cannot tell whether anything is wrong.",
            noAlertsText(state(AlertSource.entries.toSet() - AlertSource.DIUN, setOf(AlertSource.DIUN))),
        )
        assertEquals(
            "Diun alone does not know",
            "Helix cannot tell whether anything is wrong.",
            noAlertsText(state(AlertSource.entries.toSet() - AlertSource.DIUN)),
        )
    }

    @Test
    fun `an alert says where, what and for how long`() {
        val now = 100 * MINUTE
        val core = TermixHost(id = 1L, name = "core")
        assertEquals(Line("core, 94% used", Tone.ERROR), alertLine(alert, core, now))
        assertEquals(
            Line("core, 94% used, for 12 minutes", Tone.ERROR),
            alertLine(alert.copy(triggeredAtEpochMs = now - 12 * MINUTE), core, now),
        )
        assertEquals(
            "a clock that runs ahead gives no time",
            Line("core, 94% used", Tone.WARNING),
            alertLine(alert.copy(triggeredAtEpochMs = now + 1, severity = AlertSeverity.WARNING), core, now),
        )
        assertEquals(
            "what repeats is said once",
            Line("nas.example.com:9100, 94% used", Tone.ERROR),
            alertLine(alert.copy(targetHostName = null, instance = "nas.example.com:9100"), null, now),
        )
        assertEquals(
            Line("Host unknown"),
            alertLine(
                alert.copy(targetHostName = "host unknown", summary = alert.title, severity = AlertSeverity.INFO),
                host = null,
                nowMs = now,
            ),
        )
        assertEquals(
            Line("192.0.2.9", Tone.ERROR),
            alertLine(alert.copy(instance = "192.0.2.9", summary = "192.0.2.9"), host = null, nowMs = now),
        )
        assertEquals(Line("", Tone.ERROR), alertLine(alert.copy(summary = ""), host = null, nowMs = now))
    }

    @Test
    fun `the check says how old it is`() {
        assertEquals("Checked just now", checkedLabel(0, MINUTE - 1))
        assertEquals("Checked just now", checkedLabel(updatedMs = 5, nowMs = 0))
        assertEquals("Checked 1 minute ago", checkedLabel(0, MINUTE))
        assertEquals("Checked 2 hours ago", checkedLabel(0, 130 * MINUTE))
    }

    private companion object {
        const val MINUTE = 60_000L
    }
}
