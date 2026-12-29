package com.onyxlens.helix.ui.panels

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OverflowMenuTest {

    @Test
    fun homeSpace_listsDetachRowsFirstInStreamTerminalWorkspaceOrder() {
        val entries = overflowMenuEntries(canDetach = true, hasTrackpad = false)
        assertEquals(
            listOf("Detach stream", "Detach terminal", "Detach workspace", "Settings", "Refresh homelab", "Sign out"),
            entries.map { it.label },
        )
        assertEquals(listOf("stream", "terminal", "workspace"), entries.mapNotNull { it.panelId })
    }

    @Test
    fun withoutDetach_noDetachRowAppears() {
        val entries = overflowMenuEntries(canDetach = false, hasTrackpad = false)
        assertTrue(entries.none { it.action == OverflowAction.DETACH })
    }

    @Test
    fun trackpadAppearsOnlyWhenAvailable() {
        val bare = overflowMenuEntries(canDetach = false, hasTrackpad = false)
        assertEquals(
            listOf(OverflowAction.SETTINGS, OverflowAction.REFRESH, OverflowAction.SIGN_OUT),
            bare.map { it.action },
        )
        val full = overflowMenuEntries(canDetach = false, hasTrackpad = true)
        assertEquals(
            listOf(
                OverflowAction.SETTINGS,
                OverflowAction.REFRESH,
                OverflowAction.TRACKPAD,
                OverflowAction.TRACKPAD_GUIDE,
                OverflowAction.SIGN_OUT,
            ),
            full.map { it.action },
        )
        assertEquals(
            listOf("Settings", "Refresh homelab", "Trackpad deck", "Trackpad guide", "Sign out"),
            full.map { it.label },
        )
    }

    @Test
    fun glassesMenu_hasTrackpadGuideWithoutTheDeck() {
        val entries = overflowMenuEntries(canDetach = false, hasTrackpad = false, hasTrackpadGuide = true)
        assertEquals(
            listOf(
                OverflowAction.SETTINGS,
                OverflowAction.REFRESH,
                OverflowAction.TRACKPAD_GUIDE,
                OverflowAction.SIGN_OUT,
            ),
            entries.map { it.action },
        )
        assertEquals(
            listOf("Settings", "Refresh homelab", "Trackpad guide", "Sign out"),
            entries.map { it.label },
        )
    }

    @Test
    fun homeSpaceWithGlasses_listsTrackpadGuideRightAfterTrackpadDeck() {
        val entries = overflowMenuEntries(canDetach = true, hasTrackpad = true)
        assertEquals(
            listOf(
                "Detach stream",
                "Detach terminal",
                "Detach workspace",
                "Settings",
                "Refresh homelab",
                "Trackpad deck",
                "Trackpad guide",
                "Sign out",
            ),
            entries.map { it.label },
        )
    }
}
