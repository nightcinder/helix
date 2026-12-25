package com.onyxlens.helix.ui.house

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput

/** Says to the click handlers of a control whether the pointer that comes up now was dragged. */
internal class DragWatch {
    var dragged = false
        private set

    fun start() {
        dragged = false
    }

    fun moved() {
        dragged = true
    }
}

/**
 * Tells [watch] when a pointer moves further than a click does, also when it comes back. Compose calls it a click as
 * long as the pointer comes up inside the control, and a bar is as wide as the window. This only looks, before anything
 * in the control does, so a list around it still scrolls.
 */
internal fun Modifier.watchDrags(watch: DragWatch): Modifier = pointerInput(watch) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        watch.start()
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val pointer = event.changes.firstOrNull { it.id == down.id }
            if (pointer != null && (pointer.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                watch.moved()
            }
        } while (event.changes.any { it.pressed })
        // The click is told between the two passes. After that a key or a screen reader can press the control.
        awaitPointerEvent(PointerEventPass.Final)
        watch.start()
    }
}
