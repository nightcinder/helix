package com.onyxlens.helix.ui.parts

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Test

class MenuPositionTest {

    private val window = IntSize(1000, 800)
    private val menu = IntSize(200, 300)

    private fun at(anchor: IntRect, menu: IntSize = this.menu) = menuPosition(anchor, menu, window, gap = 8)

    @Test
    fun `a menu opens below its button and lines up with its start`() {
        assertEquals(IntOffset(100, 58), at(IntRect(100, 10, 148, 50)))
    }

    @Test
    fun `at the right edge it lines up with the end of its button`() {
        assertEquals(IntOffset(790, 58), at(IntRect(942, 10, 990, 50)))
    }

    @Test
    fun `at the bottom it opens above`() {
        assertEquals(IntOffset(100, 442), at(IntRect(100, 750, 148, 790)))
    }

    @Test
    fun `a menu as large as the window starts at the margin`() {
        assertEquals(IntOffset(8, 8), at(IntRect(500, 400, 548, 448), IntSize(984, 784)))
    }
}
