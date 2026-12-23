package com.onyxlens.helix.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

private val EdgeLight = Color(red = 208, green = 224, blue = 196)

/** The 1px inner edge of light that separates one near-black surface from the next. Helix draws no shadows. */
object HelixEdge {
    val Panel = BorderStroke(1.dp, EdgeLight.copy(alpha = 0.09f))
    val Tile = BorderStroke(1.dp, EdgeLight.copy(alpha = 0.045f))
    val Control = BorderStroke(1.dp, EdgeLight.copy(alpha = 0.06f))
    val Selected = BorderStroke(1.dp, EdgeLight.copy(alpha = 0.13f))
}

/** Colours of a pickable item: rail row, tab, chip, dock toggle, modifier key. */
@Immutable
data class HelixItemColors(
    val container: Color,
    val content: Color,
    /** Icons and the second line of text. */
    val secondary: Color,
    val edge: BorderStroke?,
)

/**
 * The one selected state in Helix: forest fill, brighter text, inner edge. [idleContainer] is what the item looks like
 * when it is not selected: transparent on a rail or in the dock, [HelixTile] when it stands alone.
 */
fun helixItemColors(selected: Boolean, idleContainer: Color = Color.Transparent): HelixItemColors = when {
    selected -> HelixItemColors(HelixSelected, HelixText, HelixTextStrong, HelixEdge.Selected)
    idleContainer == Color.Transparent -> HelixItemColors(idleContainer, HelixTextStrong, HelixTextSecondary, null)
    else -> HelixItemColors(idleContainer, HelixTextStrong, HelixTextSecondary, HelixEdge.Tile)
}

/** Clips to [shape] and draws the fill and inner edge of [colors]. Put the click handler after it. */
fun Modifier.helixItem(colors: HelixItemColors, shape: Shape): Modifier = this
    .clip(shape)
    .background(colors.container)
    .then(colors.edge?.let { Modifier.border(it, shape) } ?: Modifier)
