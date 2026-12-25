package com.onyxlens.helix.spotify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpotifyPlayWishTest {
    private var nowMs = 0L
    private val wish = SpotifyPlayWish { nowMs }

    @Test
    fun theWish_isShown_untilSpotifyHadTimeToTell() {
        for (asked in listOf(true, false)) {
            val number = wish.asked(asked)
            nowMs += 60_000
            assertEquals("its answer is still on the way", asked, wish.shown(!asked))
            wish.worked(number, asked)
            nowMs += 4_000
            assertEquals(asked, wish.shown(!asked))
            nowMs += 1
            assertEquals(!asked, wish.shown(!asked))
        }
    }

    @Test
    fun aWishThatFails_givesBackWhatWasTrueBefore_unlessAnotherOneCame() {
        wish.shown(false)
        val play = wish.asked(true)
        val pause = wish.asked(false)
        assertNull(wish.failed(play))
        assertEquals(false, wish.failed(pause))

        wish.worked(wish.asked(true), true)
        assertEquals("the music that was started plays on", true, wish.failed(wish.asked(false)))
    }

    @Test
    fun anotherSong_endsOnlyAPause() {
        wish.asked(false)
        wish.forgetPause()
        assertEquals(true, wish.shown(true))
        wish.asked(true)
        wish.forgetPause()
        assertEquals(true, wish.shown(false))
    }
}
