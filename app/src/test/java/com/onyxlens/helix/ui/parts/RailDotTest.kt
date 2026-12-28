package com.onyxlens.helix.ui.parts

import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.onyxlens.helix.ui.theme.HelixTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w700dp-h800dp")
class RailDotTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun aDot_changesNeitherTheTextNorTheSizeOfARow() {
        assertNull(RailItem("a", "Plain", "Lights off").dot)
        composeRule.setContent {
            HelixTheme {
                RailDetail(
                    items = listOf(
                        RailItem("a", "Plain", "2 lights on"),
                        RailItem("b", "Dotted", "3 lights on", dot = Color.Yellow),
                    ),
                    selected = null,
                    onSelect = {},
                    detailOpen = false,
                    onDetailOpenChange = {},
                    backLabel = "All",
                ) {}
            }
        }
        val plain = composeRule.onNodeWithText("2 lights on").getUnclippedBoundsInRoot()
        val dotted = composeRule.onNodeWithText("3 lights on").getUnclippedBoundsInRoot()
        assertEquals(plain.right - plain.left, dotted.right - dotted.left)
        assertEquals(plain.bottom - plain.top, dotted.bottom - dotted.top)
    }

    @Test
    fun aDot_leavesRoomAtTheEndForLongText() {
        val longPlain = "p".repeat(200)
        val longDotted = "d".repeat(200)
        composeRule.setContent {
            HelixTheme {
                RailDetail(
                    items = listOf(
                        RailItem("a", longPlain, "one", dot = null),
                        RailItem("b", longDotted, "two", dot = Color.Yellow),
                    ),
                    selected = null,
                    onSelect = {},
                    detailOpen = false,
                    onDetailOpenChange = {},
                    backLabel = "All",
                ) {}
            }
        }
        val plain = composeRule.onNodeWithText(longPlain, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val dotted = composeRule.onNodeWithText(longDotted, useUnmergedTree = true).getUnclippedBoundsInRoot()
        // The dotted row's text stops 12 dp earlier, clear of the 8 dp dot drawn 14..22 dp from the end.
        assertEquals((plain.right - plain.left).value - 12f, (dotted.right - dotted.left).value, 1f)
    }
}
