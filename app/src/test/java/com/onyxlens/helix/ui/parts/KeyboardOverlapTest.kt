package com.onyxlens.helix.ui.parts

import org.junit.Assert.assertEquals
import org.junit.Test

class KeyboardOverlapTest {

    @Test
    fun `only the part of the keyboard over the panel counts`() {
        assertEquals("a panel to the edge of the window", 900, keyboardOverlap(keyboard = 900, below = 0))
        assertEquals("a panel above the navigation bar", 660, keyboardOverlap(keyboard = 900, below = 240))
        assertEquals("the keyboard is closed", 0, keyboardOverlap(keyboard = 0, below = 240))
        assertEquals("a panel that ends below the window", 900, keyboardOverlap(keyboard = 900, below = -10))
    }
}
