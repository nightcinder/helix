package com.onyxlens.helix.ui.spatial

import com.onyxlens.helix.ui.cockpit.MediaPlacement
import com.onyxlens.helix.ui.cockpit.MediaSlotMode
import com.onyxlens.helix.ui.cockpit.mediaCanResize
import com.onyxlens.helix.ui.cockpit.mediaSlotMode
import com.onyxlens.helix.ui.cockpit.videoInCentre
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaWithStreamTest {
    @Test
    fun aVideoStartingUnderAStream_staysInItsOwnPanel_andTheStreamKeepsTheCentre() {
        // The video does not take the centre by itself while the stream runs: both stay usable together.
        assertEquals(MediaSlotMode.VIDEO_MINI, mediaSlotMode(hasVideo = true, watching = videoInCentre(false, false)))
        assertTrue(mediaCanResize(MediaPlacement.COMPACT, videoSwap = false))
    }

    @Test
    fun withoutAStream_aVideoStaysWhereItIsUntilEnlarged() {
        assertTrue(mediaCanResize(MediaPlacement.COMPACT, videoSwap = false))
    }

    @Test
    fun whileAStreamRuns_theCompactSlotOffersNoCentreTakeover() {
        assertFalse(mediaCanResize(MediaPlacement.COMPACT, videoSwap = false, streamUnderWay = true))
        assertTrue(mediaCanResize(MediaPlacement.CENTER, videoSwap = false, streamUnderWay = true))
    }

    @Test
    fun aStreamThatStartsUnderAnEnlargedVideo_keepsTheCentre() {
        assertFalse(videoInCentre(watching = false, videoSwap = false))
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
