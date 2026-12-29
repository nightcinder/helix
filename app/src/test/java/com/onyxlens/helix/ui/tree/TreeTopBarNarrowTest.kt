package com.onyxlens.helix.ui.tree

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.ui.parts.HelixMenuHost
import com.onyxlens.helix.ui.theme.HelixTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Long picker labels shrink with ellipsis; Alerts and the 48dp Menu stay full width and tappable. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1200dp-h900dp")
class TreeTopBarNarrowTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Suppress("LongMethod") // One top bar covers every label and width case.
    @Test
    fun longPickerLabels_keepAlertsAndMenuFullWidthAndTappable() {
        var width by mutableStateOf(320)
        var hostName by mutableStateOf<String?>("workstation-long-name")
        var hostState by mutableStateOf<String?>("Disk 94%")
        var hostsFailed by mutableStateOf(false)
        var alerts = 0
        var settings = 0

        composeRule.setContent {
            HelixTheme {
                HelixMenuHost {
                    Box(Modifier.width(width.dp)) {
                        TreeTopBar(
                            hostName = hostName,
                            hostState = hostState,
                            hostOptions = emptyList(),
                            hostSummary = { "" },
                            hostsLoading = false,
                            hostsFailed = hostsFailed,
                            selectedHost = null,
                            onPickHost = {},
                            onRefreshHosts = {},
                            alertCount = 2,
                            onAlerts = { alerts++ },
                            inFullSpace = true,
                            isXr = true,
                            treeVisible = true,
                            tabsVisible = true,
                            canDetach = false,
                            canUseTrackpad = false,
                            onRefresh = {},
                            onSnippets = {},
                            onSwitchSpace = {},
                            onRecenter = {},
                            onTrackpad = {},
                            onToggleTree = {},
                            onToggleTabs = {},
                            onDetach = {},
                            onSettings = { settings++ },
                            onSignOut = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val cases = listOf(
            Triple(320, "workstation-long-name", "Disk 94%"),
            Triple(420, "workstation-long-name", "Disk 94%"),
            Triple(320, null, null),
            Triple(420, null, null),
        )
        for ((w, name, state) in cases) {
            composeRule.runOnIdle {
                width = w
                hostName = name
                hostState = state
                hostsFailed = name == null
            }
            composeRule.waitForIdle()
            val menu = composeRule.onNodeWithContentDescription("Menu")
                .assertIsDisplayed().getUnclippedBoundsInRoot()
            val alertNode = composeRule.onNodeWithContentDescription("Alerts")
                .assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue("menu inside $w dp", menu.right <= w.dp)
            assertTrue("alerts inside $w dp", alertNode.right <= w.dp)
            assertTrue("menu is at least 48 dp at $w", (menu.right - menu.left) >= 48.dp)
            assertTrue("alerts is wider than 48 dp at $w", (alertNode.right - alertNode.left) > 48.dp)
            assertTrue("alerts left of menu at $w", alertNode.right <= menu.left)
        }

        composeRule.runOnIdle {
            width = 1000
            hostName = "desktop"
            hostState = "Online"
            hostsFailed = false
        }
        composeRule.waitForIdle()
        val shortPicker = composeRule.onNodeWithContentDescription("Stream PC").getUnclippedBoundsInRoot()
        val shortAlerts = composeRule.onNodeWithContentDescription("Alerts").getUnclippedBoundsInRoot()
        assertTrue("short picker stays compact left", shortPicker.right < shortAlerts.left)

        composeRule.onNodeWithContentDescription("Alerts").performClick()
        composeRule.waitForIdle()
        assertEquals(1, alerts)
        composeRule.onNodeWithContentDescription("Menu").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Settings").performClick()
        composeRule.waitForIdle()
        assertEquals(1, settings)
    }
}
