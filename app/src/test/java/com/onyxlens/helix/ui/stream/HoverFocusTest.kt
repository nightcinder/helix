package com.onyxlens.helix.ui.stream

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HoverFocusTest {

    private var free = false
    private val hover = HoverFocus { free }
    private val here = Offset(300f, 200f)

    private fun rests(type: PointerEventType) = assertFalse("$type", hover.asksFor(type, here))

    @Test
    fun aPointerThatRests_neverTakesTheFocus() {
        rests(PointerEventType.Enter)
        repeat(3) {
            rests(PointerEventType.Move)
            rests(PointerEventType.Scroll)
            rests(PointerEventType.Move)
        }
        rests(PointerEventType.Exit)
        rests(PointerEventType.Enter)
        rests(PointerEventType.Move)
        assertTrue(hover.asksFor(PointerEventType.Move, here + Offset(2f, 0f)))
        assertFalse("once is enough", hover.asksFor(PointerEventType.Move, here + Offset(4f, 0f)))
    }

    @Test
    fun aWheelTurnBeforeAnythingElse_isNoMovementEither() {
        rests(PointerEventType.Scroll)
        rests(PointerEventType.Move)
        assertTrue(hover.asksFor(PointerEventType.Move, here + Offset(0f, 5f)))
    }

    @Test
    fun aSlowPointer_getsThereToo() {
        rests(PointerEventType.Enter)
        assertFalse(hover.asksFor(PointerEventType.Move, here + Offset(0.4f, 0f)))
        assertFalse(hover.asksFor(PointerEventType.Move, here + Offset(0.8f, 0f)))
        assertTrue(hover.asksFor(PointerEventType.Move, here + Offset(1.2f, 0f)))
    }

    @Test
    fun aFreeFocus_isTakenAtOnce() {
        free = true
        assertTrue(hover.asksFor(PointerEventType.Enter, here))
    }
}
