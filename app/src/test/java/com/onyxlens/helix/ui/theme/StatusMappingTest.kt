package com.onyxlens.helix.ui.theme

import com.onyxlens.helix.core.model.AuthComponentState
import com.onyxlens.helix.core.model.TerminalConnectionState
import com.onyxlens.helix.ui.auth.statusAndLabel
import com.onyxlens.helix.ui.terminal.toHelixStatus
import org.junit.Assert.assertEquals
import org.junit.Test

/** What the status dots on terminal tabs and on the sign-in page say. */
class StatusMappingTest {

    @Test
    fun `a terminal tab is green only while it is connected`() {
        val expected = mapOf(
            TerminalConnectionState.Connected to HelixStatus.Healthy,
            TerminalConnectionState.Connecting to HelixStatus.Warning,
            TerminalConnectionState.Reconnecting to HelixStatus.Warning,
            TerminalConnectionState.DataExpired to HelixStatus.Error,
            TerminalConnectionState.Error to HelixStatus.Error,
            TerminalConnectionState.Disconnected to HelixStatus.Unknown,
        )
        assertEquals(expected, TerminalConnectionState.entries.associateWith { it.toHelixStatus() })
    }

    @Test
    fun `a sign-in component is green only while it is valid, and every state has its own word`() {
        val shown = AuthComponentState.entries.associateWith { it.statusAndLabel() }
        assertEquals(
            listOf(AuthComponentState.VALID),
            shown.filterValues { (status, _) -> status == HelixStatus.Healthy }.keys.toList(),
        )
        assertEquals(HelixStatus.Unknown, shown.getValue(AuthComponentState.UNAUTHENTICATED).first)
        assertEquals(HelixStatus.Error, shown.getValue(AuthComponentState.EXPIRED).first)
        assertEquals(shown.size, shown.values.map { (_, label) -> label }.toSet().size)
    }
}
