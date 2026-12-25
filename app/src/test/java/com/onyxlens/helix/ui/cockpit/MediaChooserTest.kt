package com.onyxlens.helix.ui.cockpit

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaChooserTest {
    @Test
    fun plezyAndYoutubeProvideOwnVideoSurface() {
        assertFalse(mediaChoiceProvidesOwnSurface(null))
        assertFalse(mediaChoiceProvidesOwnSurface(MediaChoice.SPOTIFY))
        assertTrue(mediaChoiceProvidesOwnSurface(MediaChoice.PLEZY))
        assertTrue(mediaChoiceProvidesOwnSurface(MediaChoice.YOUTUBE))
    }

    @Test
    fun youtubeIsAChoice() {
        assertTrue(MediaChoice.YOUTUBE in MediaChoice.entries)
    }
}
