package com.onyxlens.helix.ui.parts

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import com.onyxlens.helix.ui.theme.HelixTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PageOverTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var page by mutableStateOf<String?>(null)
    private var backsUnderneath = 0

    private fun show() = composeRule.setContent {
        HelixTheme {
            PageOver(
                page = page,
                sameWhen = { it },
                keysBack = false,
                pageContent = {
                    BackHandler { page = null }
                    Text(it)
                },
            ) { Counter() }
        }
    }

    /** Fills the screen and counts its presses. It asks for Back late, as all inside a BoxWithConstraints does. */
    @Composable
    private fun Counter() = BoxWithConstraints {
        var presses by remember { mutableIntStateOf(0) }
        BackHandler { backsUnderneath++ }
        Box(Modifier.size(maxWidth, maxHeight).clickable { presses++ }) { Text("pressed $presses") }
    }

    private fun pressAnEmptyPart() = composeRule.onRoot().performTouchInput { click(center) }

    private fun back() {
        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
    }

    @Test
    fun aPressOnAnEmptyPartOfThePage_doesNotReachWhatIsUnderIt_whichComesBackAsItWas() {
        show()
        pressAnEmptyPart()
        page = "Settings"
        composeRule.waitForIdle()
        composeRule.onNodeWithText("pressed 1").assertDoesNotExist()
        pressAnEmptyPart()

        page = null
        composeRule.onNodeWithText("pressed 1").assertExists()
        pressAnEmptyPart()
        composeRule.onNodeWithText("pressed 2").assertExists()
    }

    @Test
    fun back_goesToThePage_alsoWhenBothAreBuiltAtOnce_andThenToWhatIsUnderIt() {
        page = "Settings"
        show()
        composeRule.waitForIdle()
        back()
        assertNull(page)
        assertEquals(0, backsUnderneath)
        back()
        assertEquals(1, backsUnderneath)
    }
}
