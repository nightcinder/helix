package com.onyxlens.helix.ui.tree

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.onyxlens.helix.core.model.AlertSource
import com.onyxlens.helix.core.model.MonitoringSnapshot
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.model.WolDevice
import com.onyxlens.helix.core.monitoring.MonitoringRepository
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.terminal.TerminalBufferRegistry
import com.onyxlens.helix.ui.FakeAuthManager
import com.onyxlens.helix.ui.FakeClipboardBridge
import com.onyxlens.helix.ui.FakeHomelabRepository
import com.onyxlens.helix.ui.FakeMoonlightStreamClient
import com.onyxlens.helix.ui.FakeSpatialProbe
import com.onyxlens.helix.ui.FakeTerminalTransport
import com.onyxlens.helix.ui.FakeWorkspaceTreeRepository
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.MonitoringUiState
import com.onyxlens.helix.ui.state.MonitoringViewModel
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.TreeViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1200dp-h900dp")
class TreeAlertsTabTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var checks = 0
    private var loginRetries = 0
    private val failed = MonitoringSnapshot(
        sourceErrors = mapOf(AlertSource.DIUN to "authentication failed"),
        lastUpdatedEpochMs = 1L,
    )
    private val monitoring = object : MonitoringRepository {
        override val snapshot = MutableStateFlow(failed)
        override val isLoading = MutableStateFlow(false)
        override suspend fun refresh(hosts: List<TermixHost>, wolDevices: List<WolDevice>): Result<MonitoringSnapshot> {
            checks++
            return Result.success(failed)
        }
        override fun clearData() = Unit
        override fun retryLogins() {
            loginRetries++
        }
    }

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun tryAgain_allowsOneMoreLogin() {
        val workspace = FakeWorkspaceTreeRepository()
        val tree = TreeViewModel(workspace)
        val dashboard = DashboardViewModel(
            authManager = FakeAuthManager(),
            repository = FakeHomelabRepository(),
            displayBackendDetector = DisplayBackendDetector(FakeSpatialProbe()),
            monitoringRepository = monitoring,
        )
        val env = TabEnv(
            tree = tree,
            treeState = tree.uiState.value,
            terminal = TerminalViewModel(FakeTerminalTransport(), workspace, TerminalBufferRegistry(scope)),
            stream = StreamViewModel(FakeMoonlightStreamClient(), FakeClipboardBridge()),
            dashboard = dashboard,
            dashboardState = dashboard.uiState.value,
            onCloseTab = {},
            onShowStream = {},
            monitoring = MonitoringViewModel(monitoring),
            monitoringState = MonitoringUiState(snapshot = failed),
        )
        composeRule.setContent { HelixTheme { TabContent(contentTab(TabKind.ALERTS), env) } }

        composeRule.waitForIdle()
        assertTrue("without hosts the check goes through the dashboard", checks > 0)
        assertEquals("not by opening the tab", 0, loginRetries)
        composeRule.onNodeWithText("Try again").performClick()
        assertEquals(1, loginRetries)
    }
}
