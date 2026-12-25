package com.onyxlens.helix.spotify

/**
 * When to ask Spotify again what plays, in seconds of the tick. A refusal is not asked again until [reset], a "wait"
 * is waited out, and no answer means less and less often.
 */
internal class SpotifyPollPace {
    private var wait = EVERY_S
    private var failures = 0
    private var refused = false
    private var untold: Throwable? = null

    /** Call once a second. True when it is time to ask. */
    fun tick(): Boolean {
        if (refused || --wait > 0) return false
        wait = EVERY_S
        return true
    }

    /** Takes the outcome of a poll. */
    fun ended(error: Throwable?) {
        // Nothing plays: a normal answer.
        if (error == null || error is SpotifyApiException.NotFound) {
            reset()
            return
        }
        if (++failures == 1 || untold != null) untold = error
        refused = error is SpotifyApiException.Unauthorized || error is SpotifyApiException.Forbidden
        wait = if (error is SpotifyApiException.RateLimited) {
            (error.retryAfterSeconds ?: SLOWEST_S).coerceAtLeast(EVERY_S)
        } else {
            (EVERY_S shl failures.coerceAtMost(MAX_DOUBLINGS)).coerceAtMost(SLOWEST_S)
        }
    }

    /** The failure that the user has to hear about: once for all failures in a row. Null after it was taken. */
    fun takeNews(): Throwable? = untold.also { untold = null }

    /** Nobody looked for a while, so what is on screen is old. */
    fun askSoon() {
        if (!refused) wait = 1
    }

    /** The user did something that worked, or asked for another try. */
    fun reset() {
        wait = EVERY_S
        failures = 0
        refused = false
        untold = null
    }

    private companion object {
        const val EVERY_S = 5L
        const val SLOWEST_S = 60L
        const val MAX_DOUBLINGS = 4
    }
}
