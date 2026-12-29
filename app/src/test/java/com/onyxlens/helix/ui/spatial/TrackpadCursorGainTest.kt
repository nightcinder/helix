package com.onyxlens.helix.ui.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackpadCursorGainTest {

    @Test
    fun portraitPadOnLandscapeDisplay_crossesBothAxesWithOneSwipe() {
        val (gainX, gainY) = trackpadCursorGains(
            padWidthPx = 1080f,
            padHeightPx = 2400f,
            viewportWidthPx = 1920f,
            viewportHeightPx = 1080f,
        )

        assertEquals(1920f, gainX * 1080f, 0.01f)
        assertEquals(1080f, gainY * 2400f, 0.01f)
        // A portrait pad driving a landscape display must not make vertical movement more sensitive than
        // horizontal: that is what turned finger tremor into visible cursor jitter.
        assertTrue(gainY < gainX)
    }

    @Test
    fun ultrawideDisplay_keepsVerticalGainSmall() {
        val (gainX, gainY) = trackpadCursorGains(
            padWidthPx = 1080f,
            padHeightPx = 2400f,
            viewportWidthPx = 3840f,
            viewportHeightPx = 1200f,
        )

        assertEquals(3840f, gainX * 1080f, 0.01f)
        assertEquals(1200f, gainY * 2400f, 0.01f)
        assertTrue(gainX > 1f)
        assertTrue(gainY < 1f)
    }

    @Test
    fun unknownViewport_fallsBackToTheFixedGain() {
        val fallback = TrackpadGestureMachine.DEFAULT_CURSOR_GAIN

        assertEquals(fallback to fallback, trackpadCursorGains(1080f, 2400f, 0f, 0f))
        assertEquals(fallback to fallback, trackpadCursorGains(0f, 2400f, 1920f, 1080f))
        assertEquals(fallback to fallback, trackpadCursorGains(1080f, 0f, 1920f, 1080f))
    }

    @Test
    fun machineAppliesEachAxisGain() {
        val actions = mutableListOf<TrackpadAction>()
        val machine = TrackpadGestureMachine(
            viewportWidthPx = 1920f,
            viewportHeightPx = 1080f,
            edgeBandPx = 56f,
            bottomBandPx = 72f,
            bandsTopPx = 128f,
            tapSlopPx = 8f,
            cursorGainX = 2f,
            cursorGainY = 0.5f,
        )

        machine.onFirstDown(500f, 500f, uptimeMs = 0L)
        machine.onPointerEvent(listOf(600f to 600f), uptimeMs = 16L, onAction = actions::add)

        val move = actions.filterIsInstance<TrackpadAction.MoveCursor>().single()
        assertEquals(200f, move.dxPx, 0.01f)
        assertEquals(50f, move.dyPx, 0.01f)
    }
}
