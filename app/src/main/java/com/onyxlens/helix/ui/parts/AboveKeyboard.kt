package com.onyxlens.helix.ui.parts

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.offset

/**
 * Keeps the bottom of a panel above the keyboard. `imePadding` counts from the edge of the window, so a panel that ends
 * above the phone's navigation bar would leave a gap as tall as that bar.
 */
@Composable
internal fun Modifier.aboveKeyboard(): Modifier {
    val keyboard = WindowInsets.ime
    var below by remember { mutableIntStateOf(0) }
    return onGloballyPositioned {
        below = it.findRootCoordinates().size.height - it.boundsInRoot().bottom.toInt()
    }.layout { measurable, constraints ->
        val covered = keyboardOverlap(keyboard.getBottom(this), below)
        val placeable = measurable.measure(constraints.offset(vertical = -covered))
        layout(placeable.width, placeable.height + covered) { placeable.place(0, 0) }
    }
}

/** How much of a panel a keyboard of [keyboard] pixels covers when the panel ends [below] pixels above the edge. */
internal fun keyboardOverlap(keyboard: Int, below: Int): Int = (keyboard - below.coerceAtLeast(0)).coerceAtLeast(0)
