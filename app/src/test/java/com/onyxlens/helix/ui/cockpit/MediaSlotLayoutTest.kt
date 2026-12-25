package com.onyxlens.helix.ui.cockpit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaSlotLayoutTest {
    private fun layout(
        mode: MediaSlotMode,
        visible: Boolean = true,
        available: Boolean = true,
        ownSurface: Boolean = false,
        streaming: Boolean = false,
    ) = mediaSlotLayout(mode, visible, available, ownSurface, streaming)

    @Test
    fun musicShowsHostContentInCompactSlot() {
        val l = layout(MediaSlotMode.MUSIC)
        assertEquals(CompactSlotKind.CONTENT, l.compact)
        assertFalse(l.centerHostContent)
        assertFalse(l.streamInSlot)
    }

    @Test
    fun hiddenOrUnavailableMediaShowsNothingInCompactSlot() {
        assertEquals(CompactSlotKind.NONE, layout(MediaSlotMode.MUSIC, visible = false).compact)
        assertEquals(CompactSlotKind.NONE, layout(MediaSlotMode.MUSIC, available = false).compact)
        assertEquals(CompactSlotKind.NONE, layout(MediaSlotMode.VIDEO_MINI, visible = false, ownSurface = true).compact)
    }

    @Test
    fun hostWithoutOwnSurfaceHasNoMiniVideoPanel() {
        val l = layout(MediaSlotMode.VIDEO_MINI, ownSurface = false)
        assertEquals(CompactSlotKind.NONE, l.compact)
        assertFalse(l.centerHostContent)
        assertFalse(l.streamInSlot)
    }

    @Test
    fun hostWithOwnSurfaceGetsFullVideoPanelAndMovesToCentreWhenWatching() {
        assertEquals(CompactSlotKind.CONTENT_WITH_VIDEO, layout(MediaSlotMode.VIDEO_MINI, ownSurface = true).compact)
        val watching = layout(MediaSlotMode.WATCHING, ownSurface = true, streaming = true)
        assertEquals(CompactSlotKind.NONE, watching.compact)
        assertTrue(watching.centerHostContent)
        assertTrue(watching.streamInSlot)
    }

    @Test
    fun enlargedVideoWithoutStreamKeepsTheListBesideIt() {
        val enlarged = layout(MediaSlotMode.WATCHING, ownSurface = true)
        assertEquals(CompactSlotKind.CONTENT, enlarged.compact)
        assertTrue(enlarged.centerHostContent)
        assertFalse(enlarged.streamInSlot)
        assertEquals(CompactSlotKind.NONE, layout(MediaSlotMode.WATCHING, visible = false).compact)
    }
}
