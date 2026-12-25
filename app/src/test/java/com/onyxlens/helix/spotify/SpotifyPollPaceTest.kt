package com.onyxlens.helix.spotify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpotifyPollPaceTest {
    private val pace = SpotifyPollPace()

    /** Seconds until the next question, or null when none comes within an hour. */
    private fun wait(): Int? = (1..3_600).firstOrNull { pace.tick() }

    @Test
    fun asksEveryFiveSeconds() {
        assertEquals(5, wait())
        pace.failed(null)
        assertEquals(5, wait())
    }

    @Test
    fun aRefusal_isNotAskedAgain_untilTheUserDoesSomething() {
        listOf(SpotifyApiException.Unauthorized(), SpotifyApiException.Forbidden()).forEach { refusal ->
            wait()
            assertTrue(pace.failed(refusal))
            assertEquals(null, wait())
            pace.reset()
            assertEquals(5, wait())
        }
    }

    @Test
    fun waitsAsLongAsSpotifySays() {
        wait()
        pace.failed(SpotifyApiException.RateLimited(retryAfterSeconds = 120))
        assertEquals(120, wait())
        pace.failed(SpotifyApiException.RateLimited(retryAfterSeconds = null))
        assertEquals(60, wait())
        pace.failed(SpotifyApiException.RateLimited(retryAfterSeconds = 0))
        assertEquals(5, wait())
    }

    @Test
    fun withoutAnAnswer_asksLessAndLessOften() {
        val waits = (1..6).map {
            wait()
            pace.failed(SpotifyApiException.Network("no route"))
            wait()
        }
        assertEquals(60, waits.last())
        assertEquals(10, waits.first())
        pace.failed(null)
        assertEquals(5, wait())
    }

    @Test
    fun onlyTheFirstFailureInARow_isNews() {
        assertTrue(pace.failed(SpotifyApiException.Http(502)))
        assertFalse(pace.failed(SpotifyApiException.Http(502)))
        assertFalse(pace.failed(null))
        assertTrue(pace.failed(SpotifyApiException.Http(502)))
    }

    @Test
    fun nothingPlaying_isNotAFailure() {
        assertFalse(pace.failed(SpotifyApiException.NotFound()))
        assertEquals(5, wait())
    }
}
