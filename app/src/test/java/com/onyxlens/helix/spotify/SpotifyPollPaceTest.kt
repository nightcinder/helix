package com.onyxlens.helix.spotify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class SpotifyPollPaceTest {
    private val pace = SpotifyPollPace()

    /** Seconds until the next question, or null when none comes within an hour. */
    private fun wait(): Int? = (1..3_600).firstOrNull { pace.tick() }

    @Test
    fun asksEveryFiveSeconds() {
        assertEquals(5, wait())
        pace.ended(null)
        assertEquals(5, wait())
    }

    @Test
    fun aRefusal_isNotAskedAgain_untilTheUserDoesSomething() {
        listOf(SpotifyApiException.Unauthorized(), SpotifyApiException.Forbidden()).forEach { refusal ->
            wait()
            pace.ended(refusal)
            assertEquals(null, wait())
            pace.reset()
            assertEquals(5, wait())
        }
    }

    @Test
    fun waitsAsLongAsSpotifySays() {
        wait()
        pace.ended(SpotifyApiException.RateLimited(retryAfterSeconds = 120))
        assertEquals(120, wait())
        pace.ended(SpotifyApiException.RateLimited(retryAfterSeconds = null))
        assertEquals(60, wait())
        pace.ended(SpotifyApiException.RateLimited(retryAfterSeconds = 0))
        assertEquals(5, wait())
    }

    @Test
    fun withoutAnAnswer_asksLessAndLessOften() {
        val waits = (1..6).map {
            wait()
            pace.ended(SpotifyApiException.Network("no route"))
            wait()
        }
        assertEquals(60, waits.last())
        assertEquals(10, waits.first())
        pace.ended(null)
        assertEquals(5, wait())
    }

    @Test
    fun failuresInARow_areNewsOnce_evenWhenTheyAreHeardLate() {
        val last = SpotifyApiException.Http(502)
        pace.ended(SpotifyApiException.Network("no route"))
        pace.ended(last)
        assertSame(last, pace.takeNews())
        pace.ended(last)
        assertNull(pace.takeNews())
        pace.ended(null)
        pace.ended(last)
        assertSame(last, pace.takeNews())
    }

    @Test
    fun afterABreak_asksSoon_butNotWhatWasRefused() {
        pace.ended(SpotifyApiException.Network("no route"))
        pace.askSoon()
        assertEquals(1, wait())
        pace.ended(SpotifyApiException.Forbidden())
        pace.askSoon()
        assertEquals(null, wait())
    }

    @Test
    fun nothingPlaying_isNotAFailure() {
        pace.ended(SpotifyApiException.NotFound())
        assertNull(pace.takeNews())
        assertEquals(5, wait())
    }
}
