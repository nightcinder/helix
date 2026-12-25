package com.onyxlens.helix.spotify

import java.util.concurrent.TimeUnit

/** A clock that only goes forward, also when the user sets the time. */
internal fun steadyClockMs(): Long = TimeUnit.NANOSECONDS.toMillis(System.nanoTime())

/**
 * The one record of a "wait" from Spotify. It counts for the whole app, so no call goes out while it lasts: each one
 * would be refused too, and can make the wait longer.
 */
internal class SpotifyRateLimit(private val clockMs: () -> Long) {
    private var hasWait = false
    private var untilMs = 0L

    /** Spotify refused a call. An answer that comes late does not make a longer wait shorter. */
    @Synchronized
    fun refused(retryAfterSeconds: Long?) {
        val seconds = (retryAfterSeconds ?: UNKNOWN_S).coerceAtLeast(1)
        val until = clockMs() + TimeUnit.SECONDS.toMillis(seconds)
        untilMs = if (isOver()) until else maxOf(until, untilMs)
        hasWait = true
    }

    /** Seconds to go, rounded up, and 0 without a wait. */
    @Synchronized
    fun leftSeconds(): Long = if (isOver()) 0 else (untilMs - clockMs() + MS_IN_A_SECOND - 1) / MS_IN_A_SECOND

    /** The clock can start anywhere, so without a refusal its value says nothing. */
    private fun isOver(): Boolean = !hasWait || clockMs() >= untilMs

    private companion object {
        /** Spotify counts calls over 30 seconds. */
        const val UNKNOWN_S = 30L
        const val MS_IN_A_SECOND = 1_000L
    }
}
