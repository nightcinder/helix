package com.onyxlens.helix.ui.panels

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OverflowMenuTest {

    @Test
    fun homeSpace_listsDetachRowsFirstInStreamTerminalWorkspaceOrder() {
        val entries = overflowMenuEntries(canDetach = true, hasSession = true, hasTrackpad = false)
        assertEquals(
            listOf("Detach stream", "Detach terminal", "Detach workspace", "Session", "Refresh homelab", "Sign out"),
            entries.map { it.label },
        )
        assertEquals(listOf("stream", "terminal", "workspace"), entries.mapNotNull { it.panelId })
    }

    @Test
    fun withoutDetach_noDetachRowAppears() {
        val entries = overflowMenuEntries(canDetach = false, hasSession = true, hasTrackpad = false)
        assertTrue(entries.none { it.action == OverflowAction.DETACH })
    }

    @Test
    fun trackpadAndSession_appearOnlyWhenAvailable() {
        val bare = overflowMenuEntries(canDetach = false, hasSession = false, hasTrackpad = false)
        assertEquals(listOf(OverflowAction.REFRESH, OverflowAction.SIGN_OUT), bare.map { it.action })
        val full = overflowMenuEntries(canDetach = false, hasSession = true, hasTrackpad = true)
        assertEquals(
            listOf(OverflowAction.SESSION, OverflowAction.REFRESH, OverflowAction.TRACKPAD, OverflowAction.SIGN_OUT),
            full.map { it.action },
        )
    }
}
