package com.onyxlens.helix.ui.tree

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import com.onyxlens.helix.ui.theme.HelixTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Compact list chrome: the navigation bar inset is applied once, and Back never targets a hidden scaffold. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h800dp")
class TreeAdaptiveListTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var treeVisible by mutableStateOf(true)

    private fun compactWindow() = object : WindowInfo {
        override val isWindowFocused: Boolean get() = true
        override val containerSize: IntSize get() = IntSize(400, 800)
        override val containerDpSize: DpSize get() = DpSize(400.dp, 800.dp)
    }

    @Test
    fun compactList_appliesTheNavigationBarInsetOnce() {
        val navHeight = 40.dp
        val insetPx = with(composeRule.density) { navHeight.roundToPx() }
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, insetPx))
            .build()
        val tabs = TabsState().open(contentTab(TabKind.METRICS, hostId = 1, hostName = "core"))
        composeRule.setContent {
            val window = compactWindow()
            CompositionLocalProvider(LocalDensity provides Density(1f), LocalWindowInfo provides window) {
                DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(insets)) {
                    HelixTheme {
                        AdaptiveTreeLayout(
                            tabs = tabs,
                            onSelectTab = {},
                            header = {},
                            banners = {},
                            treePane = { modifier, _ ->
                                TreePane(
                                    rows = emptyList(),
                                    loadingHosts = emptySet(),
                                    snippets = emptyList(),
                                    highlightKeys = emptySet(),
                                    onTap = {},
                                    onAction = { _, _ -> },
                                    onRunSnippet = null,
                                    modifier = modifier,
                                )
                            },
                            tabsPane = { modifier, _ -> Box(modifier) },
                            asks = false,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val rootBottom = 800.dp
        val listBottom = composeRule.onNode(
            hasScrollAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange),
        ).getUnclippedBoundsInRoot().bottom
        val stripTop = composeRule.onNodeWithText("Open tabs (1)").getUnclippedBoundsInRoot().top - 6.dp
        val chipBottom = composeRule.onNodeWithText("core").getUnclippedBoundsInRoot().bottom

        // No extra nav-bar gap above the tab strip: the inset is applied once for the whole list column.
        assertEquals(stripTop.value, listBottom.value, 1f)
        // And the strip still clears the navigation bar at the bottom of the screen.
        assertTrue(
            "chip bottom $chipBottom, root bottom $rootBottom, nav $navHeight",
            chipBottom <= rootBottom - navHeight,
        )
    }

    @Test
    fun hidingTheTree_disablesTheAdaptiveBackHandler() {
        val tabs = TabsState().open(contentTab(TabKind.METRICS, hostId = 1, hostName = "core"))
        composeRule.setContent {
            val window = compactWindow()
            CompositionLocalProvider(LocalDensity provides Density(1f), LocalWindowInfo provides window) {
                HelixTheme {
                    AdaptiveTreeLayout(
                        tabs = tabs,
                        onSelectTab = {},
                        header = {},
                        banners = {},
                        treePane = { modifier, _ -> Box(modifier) },
                        tabsPane = { modifier, _ -> Box(modifier) },
                        asks = true,
                        treeVisible = treeVisible,
                    )
                }
            }
        }
        composeRule.waitForIdle()
        assertTrue(composeRule.activity.onBackPressedDispatcher.hasEnabledCallbacks())

        composeRule.runOnIdle { treeVisible = false }
        composeRule.waitForIdle()
        assertFalse(composeRule.activity.onBackPressedDispatcher.hasEnabledCallbacks())

        composeRule.runOnIdle { treeVisible = true }
        composeRule.waitForIdle()
        assertTrue(composeRule.activity.onBackPressedDispatcher.hasEnabledCallbacks())
    }
}
