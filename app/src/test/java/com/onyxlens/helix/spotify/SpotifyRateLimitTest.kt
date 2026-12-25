package com.onyxlens.helix.spotify

import org.junit.Assert.assertEquals
import org.junit.Test

class SpotifyRateLimitTest {
    private var nowMs = 1_000L
    private val limit = SpotifyRateLimit { nowMs }

    @Test
    fun withoutARefusal_thereIsNoWait() = assertEquals(0L, limit.leftSeconds())

    @Test
    fun countsDown_andEnds() {
        // What the header says, and how long the wait is.
        listOf(7L to 7L, 120L to 120L, null to 30L, 0L to 1L, -5L to 1L).forEach { (said, seconds) ->
            limit.refused(said)
            for (left in seconds downTo 1) {
                assertEquals("$said", left, limit.leftSeconds())
                nowMs += 1_000
            }
            assertEquals(0L, limit.leftSeconds())
        }
    }

    @Test
    fun aPartOfASecond_isStillAWait() {
        limit.refused(1)
        nowMs += 999
        assertEquals(1L, limit.leftSeconds())
    }

    @Test
    fun ofTwoRefusals_theLongerWaitCounts_inEitherOrder() {
        listOf(60L to 5L, 5L to 60L).forEach { (first, second) ->
            limit.refused(first)
            limit.refused(second)
            assertEquals(60L, limit.leftSeconds())
            nowMs += 60_000
        }
    }
}
