package com.onyxlens.helix.ui.panels

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import com.onyxlens.helix.core.api.HomelabRepository
import com.onyxlens.helix.core.model.HealthSummary
import com.onyxlens.helix.core.model.HostHealthItem
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.model.TermixSnippet
import com.onyxlens.helix.core.model.WolWakeResult
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.terminal.TerminalBufferRegistry
import com.onyxlens.helix.ui.FakeAuthManager
import com.onyxlens.helix.ui.FakeHomelabRepository
import com.onyxlens.helix.ui.FakeSpatialProbe
import com.onyxlens.helix.ui.FakeTerminalTransport
import com.onyxlens.helix.ui.FakeWorkspaceTreeRepository
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val WAKE_LIMIT_MS = 91_000L

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w660dp-h680dp")
class TerminalPanelTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val core = TermixHost(id = 1L, name = "core", ip = "192.0.2.10")
    private val nas = TermixHost(id = 2L, name = "nas", ip = "192.0.2.30", macAddress = "02:00:00:00:00:01")
    private val homelab = FakeHomelabRepository().apply {
        _hosts.value = listOf(core, nas)
        _healthSummary.value = health(nasStatus = "offline")
    }
    private val terminal = TerminalViewModel(
        FakeTerminalTransport(),
        FakeWorkspaceTreeRepository(),
        TerminalBufferRegistry(scope),
    )
    private var nav by mutableStateOf(PanelNavState(leftTab = LeftTab.TERMINAL))

    @After
    fun tearDown() = scope.cancel()

    private fun health(nasStatus: String) = HealthSummary(
        hosts = listOf(
            HostHealthItem(hostId = 1L, healthy = true, status = "online"),
            HostHealthItem(hostId = 2L, status = nasStatus),
        ),
    )

    private fun show(repository: HomelabRepository = homelab) {
        val dashboard = DashboardViewModel(
            authManager = FakeAuthManager(),
            repository = repository,
            displayBackendDetector = DisplayBackendDetector(FakeSpatialProbe()),
        )
        composeRule.setContent {
            HelixTheme { TerminalPanel(terminal, dashboard, nav, onNavChange = { nav = it }) }
        }
        composeRule.waitForIdle()
    }

    private fun click(label: String) {
        composeRule.onNodeWithText(label).performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun withoutASession_itListsTheHosts_andSaysItOnce() {
        show()
        composeRule.onAllNodesWithText("Open a session").assertCountEquals(1)
        composeRule.onNodeWithText("Online").assertIsDisplayed()
        composeRule.onNodeWithText("Offline").assertIsDisplayed()
        composeRule.onAllNodesWithText("Wake").assertCountEquals(1)
        composeRule.onNode(hasText("No terminal", substring = true)).assertDoesNotExist()

        click("core")
        composeRule.onNodeWithText("Open a session").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Close core").assertIsDisplayed()
    }

    @Test
    fun plusOpensAndClosesTheList_andANewSessionClosesItToo() {
        terminal.openHostSshTab(core)
        show()
        composeRule.onNodeWithContentDescription("New session").performClick()
        composeRule.onNodeWithText("Open a session").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("New session").performClick()
        composeRule.onNodeWithText("Open a session").assertDoesNotExist()

        composeRule.onNodeWithContentDescription("New session").performClick()
        composeRule.runOnIdle { terminal.openDockerConsoleTab(1L, "core", "abc", "web") }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Open a session").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Close web").assertIsDisplayed()
    }

    @Test
    fun aHostThatDoesNotWakeUp_isSaid_andCanBeTriedAgain() {
        show()
        click("Wake")
        assertEquals(nas.id, homelab.wakeDeviceCalledWith?.third)
        composeRule.onNodeWithText("Waking").assertIsDisplayed()
        val before = homelab.dashboardRefreshes
        composeRule.mainClock.advanceTimeBy(WAKE_LIMIT_MS)
        composeRule.waitForIdle()
        assertTrue("it asks whether the host is up", homelab.dashboardRefreshes > before)
        composeRule.onNodeWithText("It did not wake up").assertIsDisplayed()
        click("Wake")
        composeRule.onNodeWithText("Waking").assertIsDisplayed()
    }

    @Test
    fun aHostThatWakesUp_losesTheWakeButton() {
        show()
        click("Wake")
        homelab._healthSummary.value = health(nasStatus = "online")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Waking").assertDoesNotExist()
        composeRule.onNodeWithText("Wake").assertDoesNotExist()
        composeRule.onAllNodesWithText("Online").assertCountEquals(2)
    }

    @Test
    fun aRefusedWake_showsWhatTermixSaid_everyTime() {
        val refusing = object : HomelabRepository by homelab {
            override suspend fun wakeDevice(macAddress: String?, hostName: String?, hostId: Long?) =
                Result.success(WolWakeResult(success = false, hostId = hostId, message = "No permission to wake"))
        }
        show(refusing)
        repeat(2) {
            click("Wake")
            composeRule.onNodeWithText("No permission to wake").assertIsDisplayed()
            composeRule.onNodeWithText("Waking").assertDoesNotExist()
        }
    }

    @Test
    fun withoutHosts_itSaysSo_andCanAskAgain() {
        homelab._hosts.value = emptyList()
        show()
        composeRule.onNodeWithText("No hosts from Termix").assertIsDisplayed()
        val before = homelab.dashboardRefreshes
        click("Refresh")
        assertTrue(homelab.dashboardRefreshes > before)
    }

    @Test
    fun aHostWhoseTerminalIsOff_isHiddenFromTheList() {
        homelab._hosts.value = listOf(core, nas.copy(enableTerminal = false))
        show()
        composeRule.onNodeWithText("core").assertExists()
        composeRule.onNodeWithText("nas").assertDoesNotExist()
    }

    @Test
    fun whenEveryHostHasItsTerminalOff_itSaysSo() {
        homelab._hosts.value = listOf(core.copy(enableTerminal = false), nas.copy(enableTerminal = false))
        show()
        composeRule.onNodeWithText("The terminal is turned off for every host in Termix").assertIsDisplayed()
        composeRule.onNodeWithText("No hosts from Termix").assertDoesNotExist()
    }

    @Test
    fun aHostWithoutAWayToWakeIt_hasNoWakeButton() {
        homelab._hosts.value = listOf(core, nas.copy(macAddress = null))
        show()
        composeRule.onNodeWithText("Offline").assertIsDisplayed()
        composeRule.onNodeWithText("Wake").assertDoesNotExist()
    }

    @Test
    fun aTabLeadsBackFromSnippets() {
        terminal.openHostSshTab(core)
        show()
        click("Snippets")
        composeRule.onNodeWithText("Search snippets").assertIsDisplayed()
        composeRule.onAllNodesWithText("core")[0].performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Search snippets").assertDoesNotExist()
        assertEquals(LeftTab.TERMINAL, nav.leftTab)
    }

    @Test
    fun theHostListOpenedWithPlus_survivesRecreation() {
        terminal.openHostSshTab(core)
        val dashboard = DashboardViewModel(
            authManager = FakeAuthManager(),
            repository = homelab,
            displayBackendDetector = DisplayBackendDetector(FakeSpatialProbe()),
        )
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent {
            HelixTheme { TerminalPanel(terminal, dashboard, nav, onNavChange = { nav = it }) }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Open a session").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("New session").performClick()
        composeRule.onNodeWithText("Open a session").assertIsDisplayed()

        restoration.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithText("Open a session").assertIsDisplayed()
    }

    @Test
    fun back_leadsFromTheHostsToTheSession() {
        terminal.openHostSshTab(core)
        show()
        composeRule.onNodeWithContentDescription("New session").performClick()
        composeRule.onNodeWithText("Open a session").assertIsDisplayed()
        composeRule.runOnIdle { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.onNodeWithText("Open a session").assertDoesNotExist()
        assertFalse("the app stays", composeRule.activity.isFinishing)
    }

    @Test
    fun plusLooksChosen_onlyWhenSomebodyChoseIt() {
        show()
        composeRule.onNodeWithContentDescription("New session").assertIsNotSelected()
        composeRule.runOnIdle { terminal.openHostSshTab(core) }
        composeRule.onNodeWithContentDescription("New session").assertIsNotSelected().performClick()
        composeRule.onNodeWithContentDescription("New session").assertIsSelected()
    }

    @Test
    fun theNewestTabIsWhole() = theNewestTabFits()

    @Test
    @Config(qualifiers = "w245dp-h680dp")
    fun theNewestTabIsWhole_inANarrowPanel() = theNewestTabFits()

    private fun theNewestTabFits() {
        show()
        listOf("core", "nas", "desktop", "backup", "gateway", "printer", "camera").forEachIndexed { i, name ->
            composeRule.runOnIdle { terminal.openHostSshTab(TermixHost(id = i + 1L, name = name)) }
            composeRule.waitForIdle()
            val close = composeRule.onNodeWithContentDescription("Close $name")
            val whole = close.getUnclippedBoundsInRoot()
            assertEquals("the end of $name", whole.right.value, close.getBoundsInRoot().right.value, 1f)
            assertEquals("the start of $name", whole.left.value, close.getBoundsInRoot().left.value, 1f)
        }
        listOf("New session" to 48.dp, "Close camera" to 48.dp).forEach { (label, least) ->
            val shown = composeRule.onNodeWithContentDescription(label).getBoundsInRoot()
            assertTrue("$label is ${shown.width} wide", shown.width >= least - 1.dp)
        }
        composeRule.onNodeWithText("Snippets").assertIsDisplayed()
    }

    @Test
    fun aResultIsSeenOverTheHostsToo() {
        homelab._snippets.value = listOf(TermixSnippet(id = 7L, name = "Uptime", command = "uptime"))
        show()
        click("Snippets")
        click("nas")
        click("Run")
        click("Snippets")
        composeRule.onNodeWithText("Open a session").assertIsDisplayed()
        composeRule.onNodeWithText("Uptime finished on nas").assertIsDisplayed()

        composeRule.runOnIdle { terminal.openHostSshTab(core) }
        composeRule.onNodeWithContentDescription("New session").performClick()
        composeRule.onNodeWithText("Uptime finished on nas").assertIsDisplayed()
    }

    @Test
    fun aResultOverTheSession_namesItsHost() {
        homelab._snippets.value = listOf(TermixSnippet(id = 7L, name = "Uptime", command = "uptime"))
        terminal.openHostSshTab(core)
        show()
        click("Snippets")
        click("nas")
        click("Run")
        click("Snippets")
        composeRule.onNodeWithText("Search snippets").assertDoesNotExist()
        composeRule.onNodeWithText("Uptime finished on nas").assertIsDisplayed()
    }
}
