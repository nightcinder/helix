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

class UrxrVideoSwapTest {
    private val swap = UrxrVideoSwap()

    private fun next(video: Boolean, stream: Boolean) = swap.next(videoPlaying = video, streamUnderWay = stream)

    @Test
    fun videoStartedUnderAStream_takesTheCentreUntilOneOfThemEnds() {
        assertFalse(next(video = false, stream = true))
        assertTrue(next(video = true, stream = true))
        assertTrue(next(video = true, stream = true))
        assertFalse(next(video = false, stream = true))
        assertTrue(next(video = true, stream = true))
        assertFalse(next(video = true, stream = false))
    }

    @Test
    fun withoutAStream_aVideoStaysWhereItIs() {
        assertFalse(next(video = true, stream = false))
    }

    @Test
    fun aStreamThatStartsUnderAVideo_keepsTheCentre() {
        next(video = true, stream = false)
        assertFalse(next(video = true, stream = true))
        assertFalse(next(video = true, stream = true))
    }

    @Test
    fun onAura_aVideoThatStartsDuringAStream_takesAndGivesBackTheCentre() {
        val auraSwap = UrxrVideoSwap()
        // Stream only.
        assertFalse(auraSwap.next(videoPlaying = false, streamUnderWay = true))
        // Video starts: it swaps into the centre by itself.
        val swapped = auraSwap.next(videoPlaying = true, streamUnderWay = true)
        assertTrue(swapped)
        assertEquals(MediaSlotMode.WATCHING, mediaSlotMode(hasVideo = true, watching = videoInCentre(false, swapped)))
        // A reconnect keeps the stream under way, so the video keeps the centre.
        assertTrue(auraSwap.next(videoPlaying = true, streamUnderWay = true))
        assertTrue(auraSwap.next(videoPlaying = true, streamUnderWay = true))
        // The video stops: the stream takes the centre again.
        val stopped = auraSwap.next(videoPlaying = false, streamUnderWay = true)
        assertFalse(stopped)
        assertFalse(videoInCentre(watching = false, videoSwap = stopped))
        assertTrue(mediaCanResize(MediaPlacement.COMPACT, stopped))
    }

    @Test
    fun onAura_aStreamStartingUnderAnEnlargedVideo_keepsTheCentre_andEndingLeavesAValidState() {
        val auraSwap = UrxrVideoSwap()
        assertFalse(auraSwap.next(videoPlaying = true, streamUnderWay = false))
        // Enlarged by the user before the stream; the stream then takes the centre (watching is reset).
        assertFalse(auraSwap.next(videoPlaying = true, streamUnderWay = true))
        assertFalse(videoInCentre(watching = false, videoSwap = false))
        // The same playing video does not swap back: only a fresh start under the stream takes the centre.
        assertFalse(auraSwap.next(videoPlaying = true, streamUnderWay = true))
        // It stops, then starts again under the stream: it swaps in.
        assertFalse(auraSwap.next(videoPlaying = false, streamUnderWay = true))
        assertTrue(auraSwap.next(videoPlaying = true, streamUnderWay = true))
        // The stream ends: the video gives the centre back (stream is idle, video compact).
        val ended = auraSwap.next(videoPlaying = true, streamUnderWay = false)
        assertFalse(ended)
        assertEquals(MediaSlotMode.VIDEO_MINI, mediaSlotMode(hasVideo = true, watching = videoInCentre(false, ended)))
    }

    @Test
    fun onAura_closingThePageWhileSwapped_returnsTheCentreToTheStream() {
        val auraSwap = UrxrVideoSwap()
        assertFalse(auraSwap.next(videoPlaying = false, streamUnderWay = true))
        assertTrue(auraSwap.next(videoPlaying = true, streamUnderWay = true))
        // Closing pauses the video, so hasVideo is false; the page resets watching too.
        assertFalse(auraSwap.next(videoPlaying = false, streamUnderWay = true))
        assertFalse(videoInCentre(watching = false, videoSwap = false))
    }

    @Test
    fun onAura_recreationWhileSwapped_fallsBackToTheNormalLayout_withNoBlackCentre() {
        UrxrVideoSwap().next(videoPlaying = true, streamUnderWay = true)
        // A new screen has a fresh swap; the playing video stays in the compact slot and the stream keeps the centre.
        val recreated = UrxrVideoSwap().next(videoPlaying = true, streamUnderWay = true)
        assertFalse(recreated)
        val mode = mediaSlotMode(hasVideo = true, watching = videoInCentre(watching = false, videoSwap = recreated))
        assertEquals(MediaSlotMode.VIDEO_MINI, mode)
        // In the compact slot Enlarge is offered; a centre page would only offer Shrink when the user enlarged it.
        assertTrue(mediaCanResize(MediaPlacement.COMPACT, recreated))
        assertFalse(mediaCanResize(MediaPlacement.CENTER, videoSwap = true))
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
