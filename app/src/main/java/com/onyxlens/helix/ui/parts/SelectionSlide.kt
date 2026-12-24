package com.onyxlens.helix.ui.parts

import androidx.compose.animation.core.animateRectAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.ui.theme.HelixMotion
import com.onyxlens.helix.ui.theme.helixItemColors
import com.onyxlens.helix.ui.theme.rememberReducedMotion

/** Where each item of a rail or a tab row sits, so that the one selected fill can slide between them. */
@Stable
internal class SelectionSlide {
    val bounds = mutableStateMapOf<Any, Rect>()
}

/** Goes on each item, directly inside the container that has [slidingSelection]. */
internal fun Modifier.slideItem(slide: SelectionSlide, key: Any): Modifier =
    onPlaced { slide.bounds[key] = it.boundsInParent() }

/**
 * Draws the shared selected state behind the item [selected]. It slides when the selection moves, and jumps under
 * reduced motion. It is drawn, not composed, so a slide does not recompose the items.
 */
@Composable
internal fun Modifier.slidingSelection(slide: SelectionSlide, selected: Any?, corner: Dp): Modifier {
    val target = selected?.let { slide.bounds[it] } ?: return this
    val bounds by animateRectAsState(
        targetValue = target,
        animationSpec = if (rememberReducedMotion()) {
            snap()
        } else {
            tween(HelixMotion.STANDARD_MS, easing = HelixMotion.StandardEasing)
        },
        label = "selectionSlide",
    )
    val colors = helixItemColors(selected = true)
    return drawBehind {
        val line = 1.dp.toPx()
        val radius = corner.toPx()
        drawRoundRect(colors.container, bounds.topLeft, bounds.size, CornerRadius(radius))
        colors.edge?.let { edge ->
            val inner = bounds.deflate(line / 2)
            drawRoundRect(edge.brush, inner.topLeft, inner.size, CornerRadius(radius - line / 2), style = Stroke(line))
        }
    }
}
