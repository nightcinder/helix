package com.onyxlens.helix.ui.panels

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneLayoutTest {
    @Test
    fun streamingControlsMoveToTheirOwnRowOnATightPhoneHeader() {
        assertEquals(StreamControlsPlacement.OWN_ROW, streamControlsPlacement(widthDp = 360, streaming = true, phone = true))
        assertEquals(StreamControlsPlacement.OWN_ROW, streamControlsPlacement(widthDp = 479, streaming = true, phone = true))
    }

    @Test
    fun controlsStayInlineWhenThereIsRoomOrNothingStreams() {
        assertEquals(StreamControlsPlacement.INLINE, streamControlsPlacement(widthDp = 480, streaming = true, phone = true))
        assertEquals(StreamControlsPlacement.INLINE, streamControlsPlacement(widthDp = 360, streaming = false, phone = true))
        assertEquals(StreamControlsPlacement.INLINE, streamControlsPlacement(widthDp = 360, streaming = true, phone = false))
    }

    @Test
    fun dockLabelsHideOnNarrowScreensAndWhileTheHudJoinsTheRow() {
        assertTrue(dockCompact(widthDp = 360, streaming = false))
        assertTrue(dockCompact(widthDp = 639, streaming = false))
        assertFalse(dockCompact(widthDp = 640, streaming = false))
        assertTrue(dockCompact(widthDp = 1499, streaming = true))
        assertFalse(dockCompact(widthDp = 1500, streaming = true))
    }

    @Test
    fun landscapeNeedsMoreWidthThanHeight() {
        assertTrue(isLandscape(widthDp = 800, heightDp = 360))
        assertFalse(isLandscape(widthDp = 360, heightDp = 800))
        assertFalse(isLandscape(widthDp = 600, heightDp = 600))
    }

    @Test
    fun immersiveOnlyForAStreamingTwoDDeviceInLandscape() {
        assertTrue(landscapeImmersive(phone = true, widthDp = 800, heightDp = 360, streaming = true))
        assertFalse(landscapeImmersive(phone = true, widthDp = 800, heightDp = 360, streaming = false))
        assertFalse(landscapeImmersive(phone = true, widthDp = 360, heightDp = 800, streaming = true))
        assertFalse(landscapeImmersive(phone = false, widthDp = 1600, heightDp = 900, streaming = true))
    }

    @Test
    fun immersiveStaysOffOutsideTheStreamArea() {
        assertFalse(
            landscapeImmersive(
                phone = true,
                widthDp = 800,
                heightDp = 360,
                streaming = true,
                area = CockpitArea.TERMINAL,
            ),
        )
        assertFalse(
            landscapeImmersive(
                phone = true,
                widthDp = 800,
                heightDp = 360,
                streaming = true,
                area = CockpitArea.WORKSPACE,
            ),
        )
    }

    @Test
    fun phoneControlsRowSwitchesToIconOnlyAt360dpSoLabelsDoNotClip() {
        assertTrue(phoneControlsCompact(360))
        assertTrue(phoneControlsCompact(399))
        assertFalse(phoneControlsCompact(400))
    }
}
