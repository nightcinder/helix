package com.onyxlens.helix.ui.parts

import org.junit.Assert.assertEquals
import org.junit.Test

class KeepInSightTest {

    @Test
    fun itScrollsNoFurtherThanItMust() {
        assertEquals("in sight already", 50, scrollToShow(60..100, now = 50, width = 100))
        assertEquals("cut off at the end", 80, scrollToShow(140..180, now = 50, width = 100))
        assertEquals("cut off at the start", 20, scrollToShow(20..60, now = 50, width = 100))
        assertEquals("wider than the row", 140, scrollToShow(140..300, now = 0, width = 100))
    }
}
