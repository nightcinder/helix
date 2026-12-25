package com.onyxlens.helix.ui.panels

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.lifecycleScope
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.terminal.TerminalBufferRegistry
import com.onyxlens.helix.ui.FakeAuthManager
import com.onyxlens.helix.ui.FakeClipboardBridge
import com.onyxlens.helix.ui.FakeHomelabRepository
import com.onyxlens.helix.ui.FakeMoonlightStreamClient
import com.onyxlens.helix.ui.FakeSpatialProbe
import com.onyxlens.helix.ui.FakeTerminalTransport
import com.onyxlens.helix.ui.FakeWorkspaceTreeRepository
import com.onyxlens.helix.ui.house.LocalHouseEnabled
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.SpatialViewModel
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val NOT_CONNECTED = "House is not connected yet"

/** Where House is, and that a build without it shows no trace of it. */
class HousePlaceLogicTest {

    @Test
    fun areas_haveHouseLast_andOnlyWhenItIsOn() {
        assertEquals(
            listOf(CockpitArea.STREAM, CockpitArea.TERMINAL, CockpitArea.WORKSPACE, CockpitArea.HOUSE),
            cockpitAreas(houseEnabled = true),
        )
        assertEquals(
            listOf(CockpitArea.STREAM, CockpitArea.TERMINAL, CockpitArea.WORKSPACE),
            cockpitAreas(houseEnabled = false),
        )
    }

    @Test
    fun aPlaceSavedBeforeHouse_isRestoredAsItWas() {
        val before = listOf(CockpitArea.WORKSPACE.ordinal, RightTab.ALERTS.ordinal, LeftTab.SNIPPETS.ordinal)
        val expected = PanelNavState(CockpitArea.WORKSPACE, RightTab.ALERTS, LeftTab.SNIPPETS)
        assertEquals(expected, PanelNavState.fromSaveable(before, houseEnabled = false))
        assertEquals(expected, PanelNavState.fromSaveable(before, houseEnabled = true))
    }

    @Test
    fun aPlaceSavedAtHouse_needsABuildWithHouse() {
        val atHouse = PanelNavState().selectArea(CockpitArea.HOUSE)
        assertEquals(atHouse, PanelNavState.fromSaveable(atHouse.toSaveable(), houseEnabled = true))
        assertNull(PanelNavState.fromSaveable(atHouse.toSaveable(), houseEnabled = false))
    }

    @Test
    fun withoutHouse_onlyTheWingFallsBack_whenAnotherAreaWasOpen() {
        val terminal = PanelNavState().selectArea(CockpitArea.HOUSE).showTerminal()
        assertEquals(RightWing.HOUSE, terminal.rightWing)
        assertEquals(
            terminal.copy(rightWing = RightWing.WORKSPACE),
            PanelNavState.fromSaveable(terminal.toSaveable(), houseEnabled = false),
        )
    }

    @Test
    fun theWing_hidesOnAPressOnWhatIsInFront() {
        val house = pressRightWing(PanelNavState(), RightWing.HOUSE, wingVisible = true)
        assertTrue(house.visible)
        assertEquals(RightWing.HOUSE, house.nav.rightWing)
        assertFalse(pressRightWing(house.nav, RightWing.HOUSE, wingVisible = true).visible)
        // The other one comes to the front instead.
        val workspace = pressRightWing(house.nav, RightWing.WORKSPACE, wingVisible = true)
        assertTrue(workspace.visible)
        assertEquals(RightWing.WORKSPACE, workspace.nav.rightWing)
    }

    @Test
    fun whatIsChosenInTheDockOfFullSpace_isTheTabInHomeSpace_andTheOtherWayRound() {
        val start = PanelNavState(area = CockpitArea.TERMINAL)
        val house = pressRightWing(start, RightWing.HOUSE, wingVisible = true).nav
        assertEquals(CockpitArea.HOUSE, house.area)
        assertEquals(CockpitArea.WORKSPACE, pressRightWing(house, RightWing.WORKSPACE, wingVisible = true).nav.area)
        // Hiding the wing chooses nothing.
        assertEquals(house, pressRightWing(house, RightWing.HOUSE, wingVisible = true).nav)

        assertEquals(RightWing.HOUSE, start.selectArea(CockpitArea.HOUSE).rightWing)
        assertEquals(RightWing.WORKSPACE, house.selectArea(CockpitArea.WORKSPACE).rightWing)
        assertEquals(RightWing.HOUSE, house.selectArea(CockpitArea.STREAM).rightWing)
    }

    @Test
    fun aHiddenWing_opensAtWhatWasPressed() {
        val nav = PanelNavState()
        assertEquals(RightWing.HOUSE, pressRightWing(nav, RightWing.HOUSE, wingVisible = false).nav.rightWing)
        val again = pressRightWing(nav, RightWing.WORKSPACE, wingVisible = false)
        assertTrue(again.visible)
        assertEquals(RightWing.WORKSPACE, again.nav.rightWing)
    }

    @Test
    fun theBell_bringsWorkspaceBackInFrontOfHouse() {
        val house = PanelNavState().selectArea(CockpitArea.HOUSE)
        assertFalse(house.copy(rightTab = RightTab.ALERTS).alertsInWing)
        val alerts = house.showAlerts()
        assertEquals(CockpitArea.WORKSPACE, alerts.area)
        assertTrue(alerts.alertsInWing)
        assertTrue(alerts.alertsInFront)
    }
}

/** The bottom bar of a phone. Home Space takes the same list of areas. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h800dp")
class HousePlacePhoneTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val houseItem = isSelectable() and hasText("House")

    @Test
    fun withHouse_theBottomBarOpensIt_andNothingThereLooksLikeAControl() {
        show(houseEnabled = true)
        composeRule.onNode(houseItem).performClick()
        composeRule.onNodeWithText(NOT_CONNECTED).assertExists()
        composeRule.onNode(hasText(NOT_CONNECTED) and hasClickAction()).assertDoesNotExist()
        composeRule.onNodeWithText("Retry").assertDoesNotExist()
    }

    @Test
    fun withoutHouse_thereIsNoItem() {
        show(houseEnabled = false)
        composeRule.onNodeWithText("House").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("House").assertDoesNotExist()
        composeRule.onNode(isSelectable() and hasText("Workspace")).assertExists()
    }

    @Test
    fun theBell_leavesHouseForTheAlerts() {
        show(houseEnabled = true)
        composeRule.onNode(houseItem).performClick()
        composeRule.onNodeWithContentDescription("Alerts", substring = true).performClick()
        composeRule.onNodeWithText(NOT_CONNECTED).assertDoesNotExist()
    }

    @Test
    fun aPlaceSavedAtHouse_opensAtTheStartArea_whenHouseIsGone() {
        // No state: the build changes only while the screen is away.
        var houseEnabled = true
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent {
            var nav by rememberSaveable(stateSaver = panelNavStateSaver(houseEnabled, CockpitArea.TERMINAL)) {
                mutableStateOf(PanelNavState(area = CockpitArea.TERMINAL))
            }
            HelixTheme { AreaTabs(cockpitAreas(houseEnabled), nav.area, onSelect = { nav = nav.selectArea(it) }) }
        }
        fun assertAt(title: String) =
            composeRule.onNode(isSelectable() and isSelected() and hasContentDescription(title)).assertExists()

        composeRule.onNode(isSelectable() and hasContentDescription("House")).performClick()
        restoration.emulateSavedInstanceStateRestore()
        assertAt("House")

        houseEnabled = false
        restoration.emulateSavedInstanceStateRestore()
        assertAt("Terminal")
    }

    private fun show(houseEnabled: Boolean) {
        val repo = FakeWorkspaceTreeRepository()
        val displays = DisplayBackendDetector(FakeSpatialProbe())
        val dashboard = DashboardViewModel(
            authManager = FakeAuthManager(),
            repository = FakeHomelabRepository().apply {
                _hosts.value = listOf(TermixHost(id = 1L, name = "core", ip = "192.0.2.10"))
            },
            displayBackendDetector = displays,
        )
        val buffers = TerminalBufferRegistry(composeRule.activity.lifecycleScope)
        val terminal = TerminalViewModel(FakeTerminalTransport(), repo, buffers)
        val workspace = WorkspaceViewModel(repo)
        val stream = StreamViewModel(FakeMoonlightStreamClient(), FakeClipboardBridge())
        val spatial = SpatialViewModel(displays)
        composeRule.setContent {
            CompositionLocalProvider(LocalHouseEnabled provides houseEnabled) {
                HelixTheme {
                    HelixPanelsHost(
                        dashboardViewModel = dashboard,
                        terminalViewModel = terminal,
                        workspaceViewModel = workspace,
                        streamViewModel = stream,
                        spatialViewModel = spatial,
                        initialArea = CockpitArea.STREAM,
                        onDetachWindow = {},
                        onRequestFullSpace = {},
                        onRequestHomeSpace = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }
}

/** The tabs of Home Space on their own. HomeHeaderTest has the whole header. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1000dp-h800dp")
class HousePlaceTabsTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun house_isTheFourthTab() {
        var area by mutableStateOf(CockpitArea.STREAM)
        composeRule.setContent {
            HelixTheme { AreaTabs(cockpitAreas(houseEnabled = true), area, onSelect = { area = it }) }
        }
        composeRule.onNode(isSelectable() and hasContentDescription("House")).performClick()
        composeRule.onNode(isSelectable() and isSelected() and hasContentDescription("House")).assertExists()
        assertEquals(CockpitArea.HOUSE, area)
    }
}
