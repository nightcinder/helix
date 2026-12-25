package com.onyxlens.helix.ui.spatial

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
