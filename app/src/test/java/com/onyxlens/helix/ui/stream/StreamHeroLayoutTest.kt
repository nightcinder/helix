package com.onyxlens.helix.ui.stream

import org.junit.Assert.assertEquals
import org.junit.Test

class StreamHeroLayoutTest {
    @Test
    fun phoneInPortraitPutsTheCardBelowTheVideo() {
        assertEquals(StreamHeroLayout.VIDEO_ABOVE_CARD, streamHeroLayout(phone = true, landscape = false))
    }

    @Test
    fun phoneInLandscapeKeepsTheCardOverTheVideo() {
        assertEquals(StreamHeroLayout.CARD_OVER_VIDEO, streamHeroLayout(phone = true, landscape = true))
    }

    @Test
    fun xrAndTabletsKeepTheCardOverTheVideo() {
        assertEquals(StreamHeroLayout.CARD_OVER_VIDEO, streamHeroLayout(phone = false, landscape = false))
        assertEquals(StreamHeroLayout.CARD_OVER_VIDEO, streamHeroLayout(phone = false, landscape = true))
    }
}
