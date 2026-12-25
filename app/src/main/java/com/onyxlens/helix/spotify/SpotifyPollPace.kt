package com.onyxlens.helix.spotify

/**
 * When to ask Spotify again what plays, in seconds of the tick. A refusal is not asked again until [reset], a "wait"
 * is waited out, and no answer means less and less often.
 */
internal class SpotifyPollPace {
    private var wait = EVERY_S
    private var failures = 0
    private var refused = false

    /** Call once a second. True when it is time to ask. */
    fun tick(): Boolean {
        if (refused || --wait > 0) return false
        wait = EVERY_S
        return true
    }

    /** Takes the outcome of a poll. True for the first failure in a row, which is the one to tell the user about. */
    fun failed(error: Throwable?): Boolean {
        // Nothing plays: a normal answer.
        if (error == null || error is SpotifyApiException.NotFound) {
            reset()
            return false
        }
        failures++
        refused = error is SpotifyApiException.Unauthorized || error is SpotifyApiException.Forbidden
        wait = if (error is SpotifyApiException.RateLimited) {
            (error.retryAfterSeconds ?: SLOWEST_S).coerceAtLeast(EVERY_S)
        } else {
            (EVERY_S shl failures.coerceAtMost(MAX_DOUBLINGS)).coerceAtMost(SLOWEST_S)
        }
        return failures == 1
    }

    /** The user did something that worked, or asked for another try. */
    fun reset() {
        wait = EVERY_S
        failures = 0
        refused = false
    }

    private companion object {
        const val EVERY_S = 5L
        const val SLOWEST_S = 60L
        const val MAX_DOUBLINGS = 4
    }
}
