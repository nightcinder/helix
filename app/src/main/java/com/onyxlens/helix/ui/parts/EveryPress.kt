package com.onyxlens.helix.ui.parts

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput

/**
 * Tells of every press in here and takes none away. With two halves beside each other the one that was used last is
 * the one that stays when the phone turns and there is only room for one. [onPress] must stay valid.
 */
internal fun Modifier.onEveryPress(onPress: () -> Unit): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) onPress()
        }
    }
}
