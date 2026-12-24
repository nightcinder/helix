package com.onyxlens.helix.ui.workspace

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.onyxlens.helix.core.model.AlertSeverity
import com.onyxlens.helix.core.model.AlertSource
import com.onyxlens.helix.core.model.DockerContainer
import com.onyxlens.helix.core.model.DockerContainerAction
import com.onyxlens.helix.core.model.MonitoringAlert
import com.onyxlens.helix.core.model.MonitoringSnapshot
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.model.TermixApiException
import com.onyxlens.helix.core.model.WolDevice
import com.onyxlens.helix.core.monitoring.MonitoringRepository
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.ui.FakeAuthManager
import com.onyxlens.helix.ui.FakeHomelabRepository
import com.onyxlens.helix.ui.FakeSpatialProbe
import com.onyxlens.helix.ui.FakeWorkspaceTreeRepository
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.MonitoringViewModel
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w900dp-h1200dp")
class WorkspaceAlertsTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val core = TermixHost(id = 1L, name = "core", ip = "192.0.2.10")
    private val nas = TermixHost(id = 2L, name = "nas", ip = "192.0.2.30")
    private val repo = FakeWorkspaceTreeRepository()
    private val opened = mutableListOf<Long>()
    private val workspace = WorkspaceViewModel(repo)

    private val monitoring = object : MonitoringRepository {
        override val snapshot = MutableStateFlow(
            MonitoringSnapshot(
                alerts = listOf(
                    MonitoringAlert(
                        id = "kuma",
                        source = AlertSource.UPTIME_KUMA,
                        severity = AlertSeverity.CRITICAL,
                        title = "Plex is down",
                        summary = "https://plex.example.com",
                        targetHostId = nas.id,
                        state = "down",
                    ),
                ),
                lastUpdatedEpochMs = 1L,
            ),
        )
        override val isLoading = MutableStateFlow(false)
        var checks = 0
        override suspend fun refresh(hosts: List<TermixHost>, wolDevices: List<WolDevice>): Result<MonitoringSnapshot> {
            checks++
            return Result.success(snapshot.value)
        }
        override fun clearData() = Unit
        var loginRetries = 0
        override fun retryLogins() {
            loginRetries++
        }
    }

    private fun containersOnNas(state: String) {
        repo._containersByHost.value = mapOf(
            nas.id to listOf(DockerContainer(id = "p1", name = "plex", state = state, hostId = nas.id)),
        )
        composeRule.waitForIdle()
    }

    private fun show(hosts: List<TermixHost> = listOf(core, nas)) {
        val dashboard = DashboardViewModel(
            authManager = FakeAuthManager(),
            repository = FakeHomelabRepository().apply { _hosts.value = hosts },
            displayBackendDetector = DisplayBackendDetector(FakeSpatialProbe()),
            monitoringRepository = monitoring,
        )
        workspace.selectHost(core.id)
        val alerts = MonitoringViewModel(monitoring)
        composeRule.setContent {
            HelixTheme {
                WorkspaceAlerts(dashboard, workspace, alerts, onOpenHost = { opened += it.id })
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun start_runsOnTheHostOfTheAlert_notOnTheOneThatIsOpen() {
        show()
        assertTrue("no login just to look", nas.id !in repo.dockerLoads)
        composeRule.onNodeWithText("Open").assertIsDisplayed()

        containersOnNas("exited")
        composeRule.onNodeWithText("Start").performClick()
        composeRule.waitForIdle()
        assertEquals(Triple(nas.id, "p1", DockerContainerAction.START), repo.lastContainerAction)
        assertEquals(emptyList<Long>(), opened)

        containersOnNas("running")
        composeRule.onAllNodesWithText("Start").assertCountEquals(0)
        composeRule.onNodeWithText("Open").performClick()
        assertEquals(listOf(nas.id), opened)
    }

    @Test
    fun tryAgain_allowsOneMoreLogin_aCheckByItselfDoesNot() {
        monitoring.snapshot.value =
            monitoring.snapshot.value.copy(sourceErrors = mapOf(AlertSource.DIUN to "authentication failed"))
        show()
        assertEquals(0, monitoring.loginRetries)
        composeRule.onNodeWithText("Try again").performClick()
        assertEquals(1, monitoring.loginRetries)
    }

    @Test
    fun aCheckByItselfWhileThereAreNoHosts_allowsNoLogin() {
        show(hosts = emptyList())
        assertTrue("it goes through the dashboard", monitoring.checks > 0)
        assertEquals(0, monitoring.loginRetries)
    }

    @Test
    fun aStartThatLeavesNothingRunning_saysSo() {
        show()
        containersOnNas("exited")
        composeRule.onNodeWithText("Start").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("plex is not seen running after the start").assertIsDisplayed()
        composeRule.onNodeWithText("Try again").assertIsDisplayed()
    }

    @Test
    fun aContainerThatWasMadeAnew_takesThePlaceOfTheOldOne() {
        show()
        containersOnNas("exited")
        repo.failures = mapOf(nas.id to TermixApiException.HttpError(404, message = "Container not found"))
        val anew = DockerContainer(id = "p2", name = "plex", state = "exited", hostId = nas.id)
        repo.beforeReply = { repo._containersByHost.value = mapOf(nas.id to listOf(anew)) }
        composeRule.onNodeWithText("Start").performClick()
        composeRule.waitForIdle()

        repo.failures = emptyMap()
        composeRule.onNodeWithText("Start").performClick()
        composeRule.waitForIdle()
        assertEquals("p2", repo.lastContainerAction?.second)
    }

    @Test
    fun anOldFailure_isNotShownInTheNextOutage() {
        show()
        containersOnNas("exited")
        repo.failures = mapOf(nas.id to TermixApiException.NetworkError("Port in use"))
        composeRule.onNodeWithText("Start").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Try again").assertIsDisplayed()

        // It came back by other means, which no read of its containers saw, and went down again later.
        val down = monitoring.snapshot.value
        val later = System.currentTimeMillis() + 1_000L
        monitoring.snapshot.value = down.copy(alerts = emptyList(), lastUpdatedEpochMs = later)
        composeRule.waitForIdle()
        monitoring.snapshot.value = down.copy(lastUpdatedEpochMs = later + 1_000L)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Start").assertIsDisplayed()
        composeRule.onAllNodesWithText("did not start", substring = true).assertCountEquals(0)
    }

    @Test
    fun aFailureBeforeTheFirstCheckAfterAPause_stays() {
        show()
        containersOnNas("exited")
        repo.failures = mapOf(nas.id to TermixApiException.NetworkError("Port in use"))
        composeRule.onNodeWithText("Start").performClick()
        composeRule.waitForIdle()
        // The list on screen was old. The check that ran meanwhile ends after the start did.
        monitoring.snapshot.value =
            monitoring.snapshot.value.copy(lastUpdatedEpochMs = System.currentTimeMillis() + 1_000L)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("plex did not start", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Try again").assertIsDisplayed()
    }

    @Test
    fun aStartThatFails_saysSoInItsRow_andCanBeTriedAgain() {
        show()
        containersOnNas("exited")
        repo.failures = mapOf(nas.id to TermixApiException.NetworkError("Port in use"))
        composeRule.onNodeWithText("Start").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("plex did not start", substring = true).assertIsDisplayed()

        repo.lastContainerAction = null
        composeRule.onNodeWithText("Try again").performClick()
        composeRule.waitForIdle()
        assertEquals(nas.id, repo.lastContainerAction?.first)
    }

    @Test
    fun signingOutDuringAStart_leavesNothingBehind() {
        show()
        containersOnNas("exited")
        repo.beforeReply = { repo.clearWorkspace() }
        composeRule.onNodeWithText("Start").performClick()
        composeRule.waitForIdle()
        assertTrue(workspace.uiState.value.actions.isEmpty())
        assertNull(workspace.uiState.value.selectedHostId)
    }
}
