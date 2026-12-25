package com.onyxlens.helix.ui.theme

import com.onyxlens.helix.core.model.TerminalConnectionState
import com.onyxlens.helix.ui.terminal.toHelixStatus
import org.junit.Assert.assertEquals
import org.junit.Test

/** What the status dots on terminal tabs say. */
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
}
