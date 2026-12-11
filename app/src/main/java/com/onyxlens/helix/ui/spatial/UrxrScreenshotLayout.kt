package com.onyxlens.helix.ui.spatial

import android.view.Display
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

internal fun canCaptureGlasses(displayId: Int?, isShowing: Boolean, isDisplayValid: Boolean): Boolean =
    displayId != null && displayId != Display.DEFAULT_DISPLAY && isShowing && isDisplayValid

internal data class ScreenshotSurfacePlacement(val source: IntRect, val destination: IntRect)

/** Origin and visible bounds use the Presentation's decor coordinates. */
internal fun screenshotSurfacePlacement(
    origin: IntOffset,
    size: IntSize,
    visible: IntRect,
    windowSize: IntSize,
): ScreenshotSurfacePlacement? {
    val bounds = IntRect(origin, size)
    val window = IntRect(IntOffset.Zero, windowSize)
    val destination = bounds.intersect(visible).intersect(window)
    if (destination.isEmpty) return null
    return ScreenshotSurfacePlacement(destination.translate(-origin), destination)
}

private val screenshotTimestamp = DateTimeFormatter
    .ofPattern("uuuuMMdd_HHmmss_SSS'Z'", Locale.ROOT)
    .withZone(ZoneOffset.UTC)

internal fun screenshotFileName(capturedAt: Instant): String =
    "Helix_${screenshotTimestamp.format(capturedAt)}.png"

internal data class ScreenshotSurfaceResult(val name: String, val copySucceeded: Boolean, val allBlack: Boolean) {
    val isBlank: Boolean get() = !copySucceeded || allBlack
}

internal fun blankScreenshotLayers(results: List<ScreenshotSurfaceResult>): List<String> =
    results.filter { it.isBlank }.map { it.name }
