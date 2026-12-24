package com.onyxlens.helix.ui.state

import com.onyxlens.helix.core.model.AlertSeverity
import com.onyxlens.helix.core.model.AlertSource
import com.onyxlens.helix.core.model.MonitoringAlert
import com.onyxlens.helix.core.model.MonitoringSnapshot
import org.junit.Assert.assertEquals
import org.junit.Test

class AlertOpenSinceTest {

    private fun check(at: Long, vararg ids: String, silent: AlertSource? = null) = MonitoringSnapshot(
        alerts = ids.map {
            MonitoringAlert(
                id = it,
                source = AlertSource.UPTIME_KUMA,
                severity = AlertSeverity.CRITICAL,
                title = it,
                summary = "",
            )
        },
        sourceErrors = silent?.let { mapOf(it to "HTTP 503") }.orEmpty(),
        lastUpdatedEpochMs = at,
    )

    private fun since(vararg checks: MonitoringSnapshot) =
        checks.fold(MonitoringUiState()) { state, next -> state.after(next) }
            .let { state -> listOf("a", "b").mapNotNull { id -> state.openSince(id)?.let { id to it } }.toMap() }

    @Test
    fun `an alert can be there since the last check that did not have it`() {
        assertEquals(mapOf("a" to 1_000L), since(check(1_000), check(31_000, "a"), check(61_000, "a")))
        assertEquals(mapOf("a" to 31_000L), since(check(1_000, "a"), check(31_000), check(61_000, "a")))
        assertEquals(
            mapOf("a" to 1_000L, "b" to 31_000L),
            since(check(1_000), check(31_000, "a"), check(61_000, "a", "b")),
        )
    }

    @Test
    fun `a source that is silent does not end its alerts`() {
        val kuma = AlertSource.UPTIME_KUMA
        assertEquals(
            1_000L,
            since(check(1_000), check(31_000, "a"), check(61_000, silent = kuma), check(91_000, "a"))["a"],
        )
        val other = AlertSource.GRAFANA
        val others = arrayOf(
            check(1_000, "a", silent = other),
            check(31_000, silent = other),
            check(61_000, "a", silent = other),
        )
        assertEquals("another silent source says nothing about it", 31_000L, since(*others)["a"])
    }

    @Test
    fun `after a pause an alert counts as a new one, that may have begun just before`() {
        assertEquals(mapOf("a" to 110_000L), since(check(1_000, "a"), check(200_000, "a")))
    }

    @Test
    fun `signing out forgets them`() {
        assertEquals(emptyMap<String, Long>(), since(check(1_000, "a"), MonitoringSnapshot()))
    }
}
