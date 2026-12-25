package com.onyxlens.helix.spotify

import org.junit.Assert.assertEquals
import org.junit.Test

class SpotifyPlayWishTest {
    private var nowMs = 0L
    private val wish = SpotifyPlayWish { nowMs }

    @Test
    fun eachPress_isTheOppositeOfTheOneBefore_whileSpotifyStillShowsTheOldState() {
        listOf(true, false).forEach { shown ->
            var expected = !shown
            repeat(4) {
                assertEquals(expected, wish.nextPress(shown))
                wish.asked(expected)
                expected = !expected
            }
            wish.asked(null)
        }
    }

    @Test
    fun whatSpotifySays_countsAgainLater_andWithoutAWish() {
        for (asked in listOf(true, false)) for (shown in listOf(true, false)) {
            wish.asked(asked)
            nowMs += 5_000
            assertEquals(!asked, wish.nextPress(shown))
            nowMs += 1
            assertEquals(!shown, wish.nextPress(shown))
            wish.asked(asked)
            wish.asked(null)
            assertEquals(!shown, wish.nextPress(shown))
        }
    }
}
