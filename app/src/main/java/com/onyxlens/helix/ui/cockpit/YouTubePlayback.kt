package com.onyxlens.helix.ui.cockpit

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * What the YouTube page says about its video, also while the view that holds it moves to another place. Android can
 * pause the video of a view that leaves the window, so what was said before the move holds until the page answers after
 * it. Main thread only. [onStarted] runs when a video starts, not when it comes back from a move.
 */
internal class YouTubePlayback(private val onStarted: () -> Unit) {
    var playing by mutableStateOf(false)
        private set

    /** The view left the window while the video played, and the page has not answered since. */
    var isMoving = false
        private set

    /** The page says that its video plays or does not. */
    fun reported(isPlaying: Boolean) {
        if (isMoving) return
        val started = isPlaying && !playing
        playing = isPlaying
        if (started) onStarted()
    }

    fun viewLeftWindow() {
        if (playing) isMoving = true
    }

    /** The answer of the page to being asked to play on after the move. */
    fun resumed(isPlaying: Boolean) {
        if (!isMoving) return
        isMoving = false
        playing = isPlaying
    }

    /** Helix paused the video, or the page that had it is gone. */
    fun stopped() {
        isMoving = false
        playing = false
    }
}
