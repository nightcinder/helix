package com.onyxlens.helix.ui.spatial

/**
 * On the glasses, a video that starts while a stream runs takes the centre column by itself, and keeps it while both
 * go on. Without a stream the video stays where it is until Enlarge. A stream that starts under a video leaves the
 * centre to the stream.
 */
internal class UrxrVideoSwap {
    private var playing = false
    private var streaming = false
    private var on = false

    /** Whether the video holds the centre column now. The same input twice gives the same answer. */
    fun next(videoPlaying: Boolean, streamUnderWay: Boolean): Boolean {
        val started = videoPlaying && !playing && streaming
        on = videoPlaying && streamUnderWay && (on || started)
        playing = videoPlaying
        streaming = streamUnderWay
        return on
    }
}
