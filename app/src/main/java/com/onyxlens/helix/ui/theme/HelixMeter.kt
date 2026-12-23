package com.onyxlens.helix.ui.theme

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp

/**
 * A thin level bar. Material's own draws a gap and a stop dot at the end of the track, which reads as a second value.
 */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
fun HelixMeter(fraction: () -> Float, color: Color, modifier: Modifier = Modifier) {
    LinearProgressIndicator(
        progress = { fraction().coerceIn(0f, 1f) },
        modifier = modifier.fillMaxWidth().height(4.dp),
        color = color,
        trackColor = HelixControl,
        strokeCap = StrokeCap.Round,
        gapSize = 0.dp,
        drawStopIndicator = {},
    )
}
