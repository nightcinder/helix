package com.onyxlens.helix.spotify

/** The videos in Helix, as far as the one who plays Spotify has to know them. */
fun interface VideoSound {
    /** Spotify plays: the video on screen pauses. */
    fun musicStarted()
}
