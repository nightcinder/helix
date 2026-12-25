package com.onyxlens.helix.ui.spatial

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.core.spatial.SpatialPanelId
import com.onyxlens.helix.ui.FakeSpatialProbe
import com.onyxlens.helix.ui.cockpit.CockpitDock
import com.onyxlens.helix.ui.cockpit.MediaSlotMode
import com.onyxlens.helix.ui.panels.CockpitArea
import com.onyxlens.helix.ui.panels.PanelNavState
import com.onyxlens.helix.ui.panels.RightTab
import com.onyxlens.helix.ui.panels.RightWing
import com.onyxlens.helix.ui.settings.SettingsField
import com.onyxlens.helix.ui.settings.SettingsQuestion
import com.onyxlens.helix.ui.settings.SettingsSection
import com.onyxlens.helix.ui.settings.SettingsState
import com.onyxlens.helix.ui.state.SpatialViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The dock of Full Space, wired as AndroidXrCockpitScreen does it: that screen itself needs an XR device. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1600dp-h800dp")
class RightWingItemsTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val spatial = SpatialViewModel(DisplayBackendDetector(FakeSpatialProbe(xrPresent = true)))
    private var nav by mutableStateOf(PanelNavState(area = CockpitArea.STREAM))
    private var mode by mutableStateOf(MediaSlotMode.MUSIC)
    private val settings = SettingsState()

    private val wingWanted: Boolean
        get() = spatial.uiState.value.panels[SpatialPanelId.RIGHT_WORKSPACE]?.visible != false

    @Before
    fun showDock() = composeRule.setContent {
        val panels by spatial.uiState.collectAsState()
        val requested = panels.panels[SpatialPanelId.RIGHT_WORKSPACE]?.visible != false
        val items = RightWingItems({ nav }, requested, mode, settings) { next, wingVisible ->
            spatial.togglePanel(SpatialPanelId.RIGHT_WORKSPACE, wingVisible)
            nav = next
        }
        HelixTheme {
            CockpitDock(
                workspaceSelected = items.isSelected(RightWing.WORKSPACE),
                onToggleWorkspace = { items.press(RightWing.WORKSPACE) },
                houseSelected = items.isSelected(RightWing.HOUSE),
                onToggleHouse = { items.press(RightWing.HOUSE) },
                alertsSelected = items.alertsSelected,
                onOpenAlerts = { items.pressAlerts() },
            )
        }
    }

    private fun press(name: String) {
        composeRule.onNode(hasContentDescription(name, substring = true)).performClick()
        composeRule.waitForIdle()
    }

    private fun assertLit(vararg names: String) = listOf("Workspace", "House").forEach { name ->
        val node = composeRule.onNode(hasContentDescription(name, substring = true) and isSelected())
        if (name in names) node.assertExists() else node.assertDoesNotExist()
    }

    @Test
    fun theTwoItems_takeTurnsInTheWing() {
        assertLit("Workspace")
        press("House")
        assertLit("House")
        press("Workspace")
        assertLit("Workspace")
    }

    @Test
    fun theTabOfHomeSpace_staysAtTheStreamAndTheTerminal() {
        for (area in listOf(CockpitArea.STREAM, CockpitArea.TERMINAL)) {
            composeRule.runOnIdle { nav = PanelNavState(area = area) }
            // Hide Workspace and show it again: all that a build without House can do here.
            press("Workspace")
            press("Workspace")
            assertLit("Workspace")
            assertEquals(area, nav.area)
            press("House")
            assertEquals(area, nav.area)
        }
    }

    @Test
    fun theTabOfHomeSpace_goesAlongBetweenWorkspaceAndHouse() {
        composeRule.runOnIdle { nav = PanelNavState(area = CockpitArea.WORKSPACE) }
        press("House")
        assertEquals(CockpitArea.HOUSE, nav.area)
        press("Workspace")
        assertEquals(CockpitArea.WORKSPACE, nav.area)
    }

    @Test
    fun aPressOnTheLitOne_hidesTheWing_andTheNextBringsItBack() {
        press("House")
        press("House")
        assertLit()
        assertFalse(wingWanted)
        press("Workspace")
        assertLit("Workspace")
        assertTrue(wingWanted)
    }

    @Test
    fun aPressWhileWatching_choosesWhatStandsThereAfterwards() {
        composeRule.runOnIdle { mode = MediaSlotMode.WATCHING }
        assertLit()
        press("House")
        // The wing stays aside, and a second press does not hide what is not in view.
        assertLit()
        press("House")
        assertTrue(wingWanted)
        composeRule.runOnIdle { mode = MediaSlotMode.VIDEO_MINI }
        assertLit("House")
    }

    @Test
    fun theBell_bringsWorkspaceBack_alsoFromAHiddenWing() {
        press("House")
        press("House")
        press("Alerts")
        assertLit("Workspace")
        assertEquals(RightTab.ALERTS, nav.rightTab)
        assertEquals(CockpitArea.WORKSPACE, nav.area)
    }

    @Test
    fun settings_openTheWingEvenWhileWatching_andADockPressClosesThem() {
        composeRule.runOnIdle { mode = MediaSlotMode.WATCHING }
        composeRule.runOnIdle { settings.open() }
        val openItems = RightWingItems({ nav }, false, MediaSlotMode.WATCHING, settings) { _, _ -> }
        assertTrue(openItems.wingVisible)
        assertLit()

        press("House")
        assertFalse(settings.isOpen)
        assertEquals(RightWing.HOUSE, nav.rightWing)
    }

    @Test
    fun dockWaysOut_askBeforeDroppingUnsavedSettingsText() {
        composeRule.runOnIdle {
            settings.open(SettingsSection.SERVERS)
            settings.type(SettingsField.TERMIX, "https://typed.example.com", saved = "")
        }
        composeRule.waitForIdle()

        for (target in listOf("Workspace", "House", "Alerts")) {
            press(target)
            assertEquals("$target asks first", SettingsQuestion.LEAVE, settings.question)
            assertTrue("$target keeps settings open", settings.isOpen)
            composeRule.runOnIdle { settings.stay() }
            composeRule.waitForIdle()
        }

        press("House")
        composeRule.runOnIdle { settings.agree() }
        composeRule.waitForIdle()
        assertFalse(settings.isOpen)
        assertEquals(RightWing.HOUSE, nav.rightWing)
    }
}
