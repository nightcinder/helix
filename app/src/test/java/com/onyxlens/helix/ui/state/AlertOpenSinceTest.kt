package com.onyxlens.helix.ui.state

import com.onyxlens.helix.core.model.AlertSeverity
import com.onyxlens.helix.core.model.AlertSource
import com.onyxlens.helix.core.model.MonitoringAlert
import com.onyxlens.helix.core.model.MonitoringSnapshot
import org.junit.Assert.assertEquals
import org.junit.Test

class AlertOpenSinceTest {

    private fun check(at: Long, vararg ids: String, silent: Boolean = false) = MonitoringSnapshot(
        alerts = ids.map {
            MonitoringAlert(
                id = it,
                source = AlertSource.UPTIME_KUMA,
                severity = AlertSeverity.CRITICAL,
                title = it,
                summary = "",
            )
        },
        sourceErrors = if (silent) mapOf(AlertSource.UPTIME_KUMA to "HTTP 503") else emptyMap(),
        lastUpdatedEpochMs = at,
    )

    private fun since(vararg checks: MonitoringSnapshot) =
        checks.fold(MonitoringUiState()) { state, next -> state.after(next) }.openSince

    @Test
    fun `an alert is open since the first check in a row that had it`() {
        assertEquals(mapOf("a" to 1_000L), since(check(1_000), check(1_000, "a"), check(31_000, "a")))
        assertEquals(mapOf("a" to 61_000L), since(check(1_000, "a"), check(31_000), check(61_000, "a")))
        assertEquals(mapOf("a" to 1_000L, "b" to 31_000L), since(check(1_000, "a"), check(31_000, "a", "b")))
    }

    @Test
    fun `a source that is silent does not end its alerts`() {
        assertEquals(1_000L, since(check(1_000, "a"), check(31_000, silent = true), check(61_000, "a"))["a"])
    }

    @Test
    fun `after a pause an alert counts as a new one`() {
        assertEquals(mapOf("a" to 200_000L), since(check(1_000, "a"), check(200_000, "a")))
    }

    @Test
    fun `signing out forgets them`() {
        assertEquals(emptyMap<String, Long>(), since(check(1_000, "a"), MonitoringSnapshot()))
    }
}
