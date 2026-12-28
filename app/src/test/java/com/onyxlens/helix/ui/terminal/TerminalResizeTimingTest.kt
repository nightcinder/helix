package com.onyxlens.helix.ui.terminal

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.ui.theme.HelixTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The terminal size: the first is told at once, a later one only once it stays for 100 ms. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w800dp-h600dp")
class TerminalResizeTimingTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun firstSizeAtOnce_andLaterSizesAfterTheyStay() {
        composeRule.mainClock.autoAdvance = false
        val told = mutableListOf<Pair<Int, Int>>()
        var width by mutableStateOf(300)
        composeRule.setContent {
            HelixTheme {
                Box(
                    Modifier.size(width.dp, 400.dp).then(
                        rememberSizeTeller(textSp = 14) { cols, rows -> told += cols to rows },
                    ),
                )
            }
        }
        composeRule.mainClock.advanceTimeByFrame()
        assertEquals("first size goes out at once", 1, told.size)
        val first = told.single()

        composeRule.runOnIdle { width = 500 }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(50)
        assertEquals("not while a keyboard may still slide", 1, told.size)
        composeRule.mainClock.advanceTimeBy(60)
        composeRule.mainClock.advanceTimeByFrame()
        assertEquals(2, told.size)
        assertNotEquals(first, told.last())

        composeRule.runOnIdle { width = 700 }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(50)
        assertEquals("later sizes wait too", 2, told.size)
        composeRule.mainClock.advanceTimeBy(60)
        composeRule.mainClock.advanceTimeByFrame()
        assertEquals(3, told.size)
    }
}
