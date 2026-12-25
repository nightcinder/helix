package com.onyxlens.helix.spotify

/**
 * What Helix asked for last: music or a pause. Spotify needs a moment to tell that it happened, and a press on play in
 * that moment means the opposite of what was just asked, not the same again.
 */
internal class SpotifyPlayWish(private val clockMs: () -> Long) {
    private var playing: Boolean? = null
    private var askedAtMs = 0L

    /** Null when a command leaves it open, or did not work. Then only what Spotify says counts. */
    fun asked(playing: Boolean?) {
        this.playing = playing
        askedAtMs = clockMs()
    }

    /** What a press on play or pause has to ask for now, when Spotify said last that it is [shownPlaying]. */
    fun nextPress(shownPlaying: Boolean): Boolean =
        !(playing?.takeIf { clockMs() - askedAtMs <= VALID_MS } ?: shownPlaying)

    private companion object {
        const val VALID_MS = 5_000L
    }
}
