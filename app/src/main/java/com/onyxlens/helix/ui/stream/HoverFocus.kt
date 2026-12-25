package com.onyxlens.helix.ui.stream

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType

/**
 * Decides when a pointer over the picture brings the keyboard focus to it. Events come without any movement too: when
 * the picture arrives or moves under a resting mouse, and around a turn of the wheel. Somebody may type in the terminal
 * meanwhile, so an event counts only when the pointer is at another place than before.
 */
internal class HoverFocus(private val mayTakeFocus: () -> Boolean) {
    private var restsAt: Offset? = null
    private var settled = false

    /** [at] is the place in the window: the place in the picture also changes when the picture moves. */
    fun asksFor(type: PointerEventType, at: Offset): Boolean {
        val from = restsAt ?: at
        val asks = when (type) {
            PointerEventType.Enter -> mayTakeFocus()
            PointerEventType.Move -> !settled && (at - from).getDistance() >= MOVED_PX
            else -> false
        }
        restsAt = if (type == PointerEventType.Enter) at else from
        settled = asks || (settled && type != PointerEventType.Enter)
        return asks
    }

    private companion object {
        /** Less than this is no movement but a rounded number. A slow pointer gets there with its next events. */
        const val MOVED_PX = 1f
    }
}
