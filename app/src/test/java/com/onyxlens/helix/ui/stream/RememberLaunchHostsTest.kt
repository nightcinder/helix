package com.onyxlens.helix.ui.stream

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.onyxlens.helix.core.model.HealthSummary
import com.onyxlens.helix.core.model.HostHealthItem
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.StreamFailure
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.model.WolDevice
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.terminal.TerminalBufferRegistry
import com.onyxlens.helix.ui.FakeAuthManager
import com.onyxlens.helix.ui.FakeClipboardBridge
import com.onyxlens.helix.ui.FakeHomelabRepository
import com.onyxlens.helix.ui.FakeMoonlightStreamClient
import com.onyxlens.helix.ui.FakeSpatialProbe
import com.onyxlens.helix.ui.FakeTerminalTransport
import com.onyxlens.helix.ui.FakeWorkspaceTreeRepository
import com.onyxlens.helix.ui.panels.CenterPanel
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.TreeViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import com.onyxlens.helix.ui.tree.ContentTab
import com.onyxlens.helix.ui.tree.TabContent
import com.onyxlens.helix.ui.tree.TabEnv
import com.onyxlens.helix.ui.tree.TabKind
import com.onyxlens.helix.ui.tree.TreeController
import com.onyxlens.helix.ui.tree.streamTab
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

/** Every layout says the same about a PC, and says it as it is now. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w800dp-h1600dp")
class RememberLaunchHostsTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val desk = TermixHost(
        id = 3,
        name = "desk",
        ip = "192.0.2.20",
        status = HostStatus.OFFLINE,
        os = "Windows 11",
    )
    private val nas = TermixHost(id = 2, name = "nas", ip = "192.0.2.30", status = HostStatus.ONLINE, os = "linux")
    private val repository = FakeHomelabRepository().apply {
        _hosts.value = listOf(desk, nas)
        _wolDevices.value = listOf(WolDevice(id = 9, hostId = 3, name = "desk"))
    }
    private val client = FakeMoonlightStreamClient()
    private val stream by lazy { StreamViewModel(client, FakeClipboardBridge()) }
    private val dashboard by lazy {
        DashboardViewModel(FakeAuthManager(), repository, DisplayBackendDetector(FakeSpatialProbe()))
    }
    private val workspace = FakeWorkspaceTreeRepository()
    private val tree by lazy { TreeViewModel(workspace) }
    private val terminal by lazy {
        TerminalViewModel(FakeTerminalTransport(), workspace, TerminalBufferRegistry(scope))
    }
    private val streamTab: ContentTab = desk.streamTab()

    @After
    fun tearDown() = scope.cancel()

    private fun showInTree() {
        val env = TabEnv(
            tree = tree,
            treeState = tree.uiState.value,
            terminal = terminal,
            stream = stream,
            dashboard = dashboard,
            dashboardState = dashboard.uiState.value,
            onCloseTab = {},
            onShowStream = {},
            monitoring = null,
        )
        composeRule.setContent { HelixTheme { TabContent(streamTab, env) } }
        composeRule.waitForIdle()
    }

    private fun theStatusFollowsTermix() {
        composeRule.onNodeWithText("Off or asleep").assertIsDisplayed()
        composeRule.onNodeWithText("Wake and start").assertIsDisplayed()
        // The health check sees it first. The host itself still has the old status.
        val healthy = HostHealthItem(hostId = desk.id, hostName = desk.name, healthy = true, status = "ok")
        repository._healthSummary.value = HealthSummary(hosts = listOf(healthy))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Off or asleep").assertDoesNotExist()
        composeRule.onNodeWithText("Start").assertIsDisplayed()
    }

    @Test
    fun inTree_thePcIsShownAsItIsNow() {
        stream.selectHost(desk)
        showInTree()
        theStatusFollowsTermix()
        composeRule.onNodeWithText("nas").assertDoesNotExist()
    }

    @Test
    fun inThePanels_thePcIsShownAsItIsNow() {
        stream.selectHost(desk)
        composeRule.setContent { HelixTheme { CenterPanel(stream, dashboard, monitoringViewModel = null) } }
        composeRule.waitForIdle()
        theStatusFollowsTermix()
        // A Linux host is not a Moonlight target and never appears in the middle panel's PC list.
        composeRule.onNodeWithText("nas").assertDoesNotExist()
    }

    @Test
    fun inTree_aSleepingPcIsWokenAndStreamedToo() {
        stream.selectHost(desk)
        showInTree()
        composeRule.onNodeWithText("Wake and start").performClick()
        composeRule.waitForIdle()
        assertEquals(3L, repository.wakeDeviceCalledWith?.third)
        assertEquals(desk.ip, client.lastConnectedConfig?.hostIp)
    }

    @Test
    fun inTree_anErrorIsStillThereWhenItsTabIsPressed() {
        showInTree()
        val controller = TreeController(tree, terminal, stream, dashboard)
        composeRule.runOnIdle { controller.select(streamTab) }
        client.fail(StreamFailure.NO_ANSWER, "timeout", hostIp = desk.ip)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("desk did not respond").assertIsDisplayed()

        composeRule.runOnIdle { controller.select(streamTab) }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("desk did not respond").assertIsDisplayed()
    }

    @Test
    fun aPcCanBeWoken_whenTermixOrTheHostItselfHasTheAddress() {
        assertFalse(canWake(nas, listOf(WolDevice(id = 9, hostId = 3))))
        assertTrue(canWake(desk, listOf(WolDevice(id = 9, hostId = 3))))
        assertTrue(canWake(nas.copy(macAddress = "02:00:00:00:00:30"), emptyList()))
    }
}
