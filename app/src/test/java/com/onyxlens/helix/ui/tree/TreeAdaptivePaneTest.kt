package com.onyxlens.helix.ui.tree

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.ui.theme.HelixTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** On a wide screen, the pane used last is the one that stays when the screen narrows to one pane. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1200dp-h900dp")
class TreeAdaptivePaneTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var narrow by mutableStateOf(false)

    private fun show() {
        val tabs = TabsState().open(contentTab(TabKind.METRICS, hostId = 1, hostName = "core"))
        composeRule.setContent {
            val window = object : WindowInfo {
                override val isWindowFocused: Boolean get() = true
                override val containerSize: IntSize
                    get() = if (narrow) IntSize(400, 800) else IntSize(1200, 900)
                override val containerDpSize: DpSize
                    get() = if (narrow) DpSize(400.dp, 800.dp) else DpSize(1200.dp, 900.dp)
            }
            CompositionLocalProvider(LocalDensity provides Density(1f), LocalWindowInfo provides window) {
                HelixTheme {
                    AdaptiveTreeLayout(
                        tabs = tabs,
                        onSelectTab = {},
                        header = {},
                        banners = {},
                        treePane = { modifier, _ ->
                            Box(modifier.testTag("tree")) { Text("TREE") }
                        },
                        tabsPane = { modifier, _ ->
                            Box(modifier.testTag("detail")) { Text("DETAIL") }
                        },
                        asks = false,
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun pressingTheTreeLast_keepsTheTreeWhenTheScreenNarrows() {
        show()
        composeRule.onNodeWithTag("tree").assertIsDisplayed()
        composeRule.onNodeWithTag("detail").assertIsDisplayed()

        // Touch the detail pane, then the tree, as on a wide screen.
        composeRule.onNodeWithTag("detail").performClick()
        composeRule.onNodeWithTag("tree").performClick()
        composeRule.waitForIdle()

        composeRule.runOnIdle { narrow = true }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("tree").assertIsDisplayed()
        composeRule.onNodeWithTag("detail").assertDoesNotExist()
    }
}
