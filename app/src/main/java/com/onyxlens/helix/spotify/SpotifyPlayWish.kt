package com.onyxlens.helix.spotify

/**
 * What Helix asked for last: music or a pause. The button shows it from the press on, because Spotify needs a moment to
 * tell that it happened. So a press always does what the button says.
 */
internal class SpotifyPlayWish(private val clockMs: () -> Long) {
    private var wish: Boolean? = null

    /** When Spotify took the wish. Null while its answer is on the way. */
    private var takenAtMs: Long? = null

    /** What Spotify said or took last. */
    private var known = false
    private var turn = 0

    /** Somebody asks for music or a pause. Hand the number back to [worked] or [failed]. */
    fun asked(playing: Boolean): Int {
        wish = playing
        takenAtMs = null
        return ++turn
    }

    fun worked(number: Int, playing: Boolean) {
        known = playing
        if (number == turn) takenAtMs = clockMs()
    }

    /** What the button has to show again. Null when somebody asked for something else since. */
    fun failed(number: Int): Boolean? {
        if (number != turn) return null
        wish = null
        return known
    }

    /** Another song may start the music again. */
    fun forgetPause() {
        if (wish == false) wish = null
    }

    fun reset() {
        wish = null
        known = false
        turn++
    }

    /** What to show when Spotify says that it is [playing]. That can be from before the wish. */
    fun shown(playing: Boolean): Boolean {
        known = playing
        val old = takenAtMs?.let { clockMs() - it > VALID_MS } == true
        if (old) wish = null
        return wish ?: playing
    }

    private companion object {
        const val VALID_MS = 4_000L
    }
}
