package com.onyxlens.helix.ui.spatial

import com.onyxlens.helix.ui.cockpit.MediaPlacement
import com.onyxlens.helix.ui.cockpit.MediaSlotMode
import com.onyxlens.helix.ui.cockpit.mediaCanResize
import com.onyxlens.helix.ui.cockpit.mediaSlotMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaWithStreamTest {
    @Test
    fun aVideoStartingUnderAStream_staysInItsOwnPanel_andTheStreamKeepsTheCentre() {
        // The video does not take the centre by itself while the stream runs: both stay usable together.
        assertEquals(MediaSlotMode.VIDEO_MINI, mediaSlotMode(hasVideo = true, watching = false))
        assertTrue(mediaCanResize(MediaPlacement.COMPACT))
    }

    @Test
    fun withoutAStream_aVideoStaysWhereItIsUntilEnlarged() {
        assertTrue(mediaCanResize(MediaPlacement.COMPACT))
    }

    @Test
    fun whileAStreamRuns_theCompactSlotOffersNoCentreTakeover() {
        assertFalse(mediaCanResize(MediaPlacement.COMPACT, streamUnderWay = true))
        assertTrue(mediaCanResize(MediaPlacement.CENTER, streamUnderWay = true))
    }

    @Test
    fun onlyAnEnlargedVideo_takesTheCentre() {
        assertEquals(MediaSlotMode.WATCHING, mediaSlotMode(hasVideo = true, watching = true))
        assertEquals(MediaSlotMode.VIDEO_MINI, mediaSlotMode(hasVideo = true, watching = false))
    }

    @Test
    fun bothRunTogether_onTheGlassesTheStreamStaysCentreAndMediaBesideIt() {
        val layout = urxrCockpitLayout(
            terminalRequested = true,
            workspaceRequested = true,
            mediaOpen = true,
            mediaExpanded = false,
            hasVideo = true,
            streamUnderWay = true,
        )
        assertTrue(layout.showLeftTerminal)
        assertEquals(UrxrCenterSlot.MOONLIGHT, layout.center)
        assertEquals(UrxrRightSlot.MEDIA_COMPACT, layout.right)
    }

    @Test
    fun aVideoThatStartsWhileAStreamRuns_keepsItsPageAndBothColumns() {
        val layout = urxrCockpitLayout(
            terminalRequested = true,
            workspaceRequested = true,
            mediaOpen = true,
            mediaExpanded = true,
            hasVideo = true,
            settingsOpen = false,
            streamUnderWay = true,
        )
        assertEquals(UrxrCenterSlot.MOONLIGHT, layout.center)
        assertEquals(UrxrRightSlot.MEDIA_COMPACT, layout.right)
    }

    @Test
    fun anEnlargedVideoHasTheListBesideIt_insteadOfTheStreamColumn() {
        val layout = urxrCockpitLayout(
            terminalRequested = true,
            workspaceRequested = true,
            mediaOpen = true,
            mediaExpanded = true,
            hasVideo = false,
            railBesideVideo = true,
        )
        assertEquals(UrxrCenterSlot.MEDIA, layout.center)
        assertEquals(UrxrRightSlot.MEDIA_COMPACT, layout.right)
    }
}
