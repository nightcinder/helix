package com.onyxlens.helix.ui.spatial

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrxrScreenshotTest {
    @Test
    fun onlyAShownPresentationOnAValidSecondaryDisplayCanBeCaptured() {
        assertFalse(canCaptureGlasses(null, isShowing = false, isDisplayValid = false))
        assertFalse(canCaptureGlasses(0, isShowing = true, isDisplayValid = true))
        assertFalse(canCaptureGlasses(2, isShowing = false, isDisplayValid = true))
        assertFalse(canCaptureGlasses(2, isShowing = true, isDisplayValid = false))
        assertTrue(canCaptureGlasses(2, isShowing = true, isDisplayValid = true))
    }

    @Test
    fun placesVideoAtItsOffsetInsideThePresentation() {
        val visible = IntRect(600, 200, 1880, 920)
        val placement = screenshotSurfacePlacement(
            origin = IntOffset(600, 200),
            size = IntSize(1280, 720),
            visible = visible,
            windowSize = IntSize(3840, 1200),
        )
        assertEquals(ScreenshotSurfacePlacement(IntRect(0, 0, 1280, 720), visible), placement)
    }

    @Test
    fun cropsVideoWithoutStretchingItWhenPartOfTheSurfaceIsOffscreen() {
        val placement = screenshotSurfacePlacement(
            origin = IntOffset(-140, 420),
            size = IntSize(1280, 900),
            visible = IntRect(-40, 450, 1120, 1320),
            windowSize = IntSize(1920, 1200),
        )
        assertEquals(
            ScreenshotSurfacePlacement(IntRect(140, 30, 1260, 780), IntRect(0, 450, 1120, 1200)),
            placement,
        )
    }

    @Test
    fun ignoresSurfacesOutsideTheWindow() {
        assertNull(
            screenshotSurfacePlacement(
                origin = IntOffset(1920, 600),
                size = IntSize(100, 100),
                visible = IntRect(1920, 600, 2020, 700),
                windowSize = IntSize(1920, 1200),
            ),
        )
    }

    @Test
    fun usesAPngFilenameWithUtcTimeAndMilliseconds() {
        val instant = Instant.parse("2026-12-10T23:59:59.042Z")
        assertEquals("Helix_20261210_235959_042Z.png", screenshotFileName(instant))
        assertEquals("Helix_20261210_235959_043Z.png", screenshotFileName(instant.plusMillis(1)))
    }

    @Test
    fun reportsBlackAndFailedLayersByNameWhileKeepingSuccessfulLayers() {
        val results = listOf(
            ScreenshotSurfaceResult("Moonlight video", copySucceeded = true, allBlack = true),
            ScreenshotSurfaceResult("Plezy 1", copySucceeded = true, allBlack = false),
            ScreenshotSurfaceResult("Plezy 2", copySucceeded = false, allBlack = false),
        )
        assertEquals(listOf("Moonlight video", "Plezy 2"), blankScreenshotLayers(results))
        assertTrue(blankScreenshotLayers(emptyList()).isEmpty())
        assertTrue(blankScreenshotLayers(listOf(results[1])).isEmpty())
    }
}
