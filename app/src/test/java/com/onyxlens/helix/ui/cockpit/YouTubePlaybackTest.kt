package com.onyxlens.helix.ui.cockpit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubePlaybackTest {
    private var starts = 0
    private val playback = YouTubePlayback { starts++ }

    @Test
    fun aStartIsToldOnce_andAgainAfterAPause() {
        playback.reported(true)
        playback.reported(true)
        assertEquals(1, starts)
        playback.reported(false)
        playback.reported(true)
        assertEquals(2, starts)
    }

    @Test
    fun aMoveThatPausesTheVideo_holdsItUntilThePageAnswers_andIsNoStart() {
        playback.reported(true)
        playback.viewLeftWindow()
        playback.reported(false)
        assertTrue(playback.playing)
        assertTrue(playback.isMoving)
        playback.resumed(true)
        assertFalse(playback.isMoving)
        assertTrue(playback.playing)
        assertEquals(1, starts)
    }

    @Test
    fun aPageThatCannotPlayOn_saysPaused() {
        playback.reported(true)
        playback.viewLeftWindow()
        playback.resumed(false)
        assertFalse(playback.playing)
    }

    @Test
    fun aPausedVideoThatMoves_staysPaused() {
        playback.reported(true)
        playback.reported(false)
        playback.viewLeftWindow()
        assertFalse(playback.isMoving)
        playback.resumed(true)
        assertFalse(playback.playing)
    }

    @Test
    fun aPauseByHelixDuringAMove_wins() {
        playback.reported(true)
        playback.viewLeftWindow()
        playback.stopped()
        playback.resumed(true)
        assertFalse(playback.playing)
        assertFalse(playback.isMoving)
    }
}
