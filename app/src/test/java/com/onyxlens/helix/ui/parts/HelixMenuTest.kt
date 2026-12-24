package com.onyxlens.helix.ui.parts

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.onyxlens.helix.ui.theme.HelixTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** On the glasses a menu in a window of its own crashes or gets no clicks, so it must stay in this one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HelixMenuTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var open by mutableStateOf(false)
    private var behind = 0
    private val picked = mutableListOf<String>()

    private fun show() = composeRule.setContent {
        HelixTheme {
            HelixMenuHost {
                Box(Modifier.fillMaxSize()) {
                    TextButton(onClick = { behind++ }, modifier = Modifier.fillMaxSize()) { Text("behind") }
                    Box {
                        TextButton(onClick = { open = true }) { Text("open") }
                        HelixMenu(expanded = open, onDismiss = { open = false }) {
                            HelixMenuItem("core", onClick = { picked += "core" })
                        }
                    }
                }
            }
        }
    }

    @Test
    fun menuOpensInTheSameWindowAndItsRowsCanBePressed() {
        show()
        composeRule.onNodeWithText("open").performClick()
        composeRule.onAllNodes(isRoot()).assertCountEquals(1)
        composeRule.onNodeWithText("core").performClick()
        assertEquals(listOf("core"), picked)
    }

    @Test
    fun aPressBesideTheMenuOnlyClosesIt() {
        show()
        composeRule.onNodeWithText("open").performClick()
        composeRule.onNode(isRoot()).performTouchInput { click(Offset(width - 2f, height - 2f)) }
        composeRule.onAllNodesWithText("core").assertCountEquals(0)
        assertEquals("the button under it was not pressed", 0, behind)
    }

    @Test
    fun backClosesTheMenuBeforeAnythingElse() {
        show()
        composeRule.onNodeWithText("open").performClick()
        composeRule.onNodeWithText("core").assertIsDisplayed()
        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.onAllNodesWithText("core").assertCountEquals(0)
        assertEquals(false, composeRule.activity.isFinishing)
    }
}
