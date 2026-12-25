package com.onyxlens.helix.ui.spatial

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.animation.core.animateValueAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Density
import androidx.xr.compose.subspace.layout.SpatialResizeEventType
import androidx.xr.compose.unit.IntVolumeSize
import com.onyxlens.helix.ui.theme.HelixMotion
import com.onyxlens.helix.ui.theme.rememberReducedMotion
import kotlin.math.roundToInt

/** How long the centre panel takes to grow when a stream starts. */
internal const val CENTRE_GROWTH_MS = 420

/** As small as a hand can make it. The dock is never larger than the panel, and here its buttons need three rows. */
internal const val CENTRE_MIN_WIDTH_DP = 360
internal const val CENTRE_MIN_HEIGHT_DP = 240

/** The centre panel as it is drawn in this frame. */
internal data class CentrePanelState(
    val size: CentreSize,
    /** On its way to another size that the app chose. A resize by hand has to wait, or is dropped. */
    val moving: Boolean,
    /**
     * The room for the dock. While the panel moves this is the narrower end of the way, so that the dock changes its
     * look once and not with every width in between.
     */
    val dockWidthDp: Int,
    /** The user has let go of the resize handle at this size. */
    val onResized: (CentreSize) -> Unit,
)

/** The resize handle at [size] in pixels. Only letting go of it counts: until then the panel itself has not changed. */
internal fun CentrePanelState.onHandle(event: SpatialResizeEventType, size: IntVolumeSize, density: Density) {
    if (event != SpatialResizeEventType.End) return
    onResized(with(density) { CentreSize(size.width.toDp().value.roundToInt(), size.height.toDp().value.roundToInt()) })
}

private val CentreSizeConverter = TwoWayConverter<CentreSize, AnimationVector2D>(
    convertToVector = { AnimationVector2D(it.widthDp.toFloat(), it.heightDp.toFloat()) },
    convertFromVector = { CentreSize(it.v1.roundToInt(), it.v2.roundToInt()) },
)

/**
 * The centre panel follows [target], from the size it has at that moment. A size set by hand holds until [target]
 * changes: a stream that starts or ends always gets the size for it. Entering and leaving [watching] is a jump.
 */
@Composable
internal fun rememberCentrePanel(target: CentreSize, watching: Boolean): CentrePanelState = key(watching) {
    var byHand by remember(target) { mutableStateOf<CentreSize?>(null) }
    val goal = byHand ?: target
    val reduced = rememberReducedMotion()
    val spec: AnimationSpec<CentreSize> = if (byHand != null || reduced) {
        snap()
    } else {
        tween(durationMillis = CENTRE_GROWTH_MS, easing = HelixMotion.StandardEasing)
    }
    val shown by animateValueAsState(goal, CentreSizeConverter, spec, label = "centreSize")
    val moving = byHand == null && shown != goal
    val startWidthDp = remember(goal) { shown.widthDp }
    CentrePanelState(
        size = shown,
        moving = moving,
        dockWidthDp = if (shown == goal) goal.widthDp else minOf(startWidthDp, goal.widthDp),
        onResized = { size -> if (!moving) byHand = size },
    )
}
