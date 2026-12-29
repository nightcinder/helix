package com.onyxlens.helix.ui.workspace

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.onyxlens.helix.core.model.DockerComposeFile
import com.onyxlens.helix.core.model.DockerContainer
import com.onyxlens.helix.core.model.DockerContainerAction
import com.onyxlens.helix.core.model.DockerStack
import com.onyxlens.helix.core.model.DockerStackAction
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.TermixApiException
import com.onyxlens.helix.core.model.HostPluginSettings
import com.onyxlens.helix.core.model.SelkiesHostSettings
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.ui.FakeAuthManager
import com.onyxlens.helix.ui.FakeHomelabRepository
import com.onyxlens.helix.ui.FakeSpatialProbe
import com.onyxlens.helix.ui.FakeWorkspaceTreeRepository
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.WorkspacePage
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w800dp-h1600dp")
class WorkspacePanelTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val core = TermixHost(id = 1L, name = "core", ip = "192.0.2.10", status = HostStatus.ONLINE)
    private val nas = TermixHost(id = 2L, name = "nas", ip = "192.0.2.30", status = HostStatus.ONLINE)
    private val desk = TermixHost(
        id = 3L,
        name = "desk",
        ip = "192.0.2.20",
        status = HostStatus.SLEEPING,
        macAddress = "02:00:00:00:00:20",
    )

    private val repo = FakeWorkspaceTreeRepository()
    private val homelab = FakeHomelabRepository()
    private val running = DockerContainer(id = "c1", name = "site", state = "running", stackName = "web")
    private val streamed = mutableListOf<Long>()
    private val consoles = mutableListOf<Pair<Long, String>>()
    private val desktops = mutableListOf<Long>()
    private lateinit var dashboard: DashboardViewModel
    private lateinit var workspace: WorkspaceViewModel
    private var alertsOpen by mutableStateOf(false)
    private var canStream by mutableStateOf(false)

    @Before
    fun setUp() {
        val loki = DockerContainer(id = "a1", name = "loki", state = "running", stackName = "core-stack")
        val grafana = DockerContainer(id = "a2", name = "grafana", state = "exited", stackName = "core-stack")
        repo._stacksByHost.value = mapOf(
            core.id to listOf(DockerStack(name = "core-stack", containers = listOf(loki, grafana))),
            nas.id to listOf(DockerStack(name = "nas-stack")),
        )
        homelab._hosts.value = listOf(core, nas, desk)
        dashboard = DashboardViewModel(
            authManager = FakeAuthManager(),
            repository = homelab,
            displayBackendDetector = DisplayBackendDetector(FakeSpatialProbe()),
        )
        workspace = WorkspaceViewModel(repo)
    }

    private fun show() {
        composeRule.setContent {
            HelixTheme {
                WorkspacePanel(
                    dashboardViewModel = dashboard,
                    workspaceViewModel = workspace,
                    monitoringViewModel = null,
                    links = WorkspaceLinks(
                        openConsole = { hostId, _, id, _ -> consoles += hostId to id },
                        stream = if (canStream) ({ streamed += it.id }) else null,
                        openDesktop = { desktops += it.id },
                    ),
                    alertsOpen = alertsOpen,
                    onAlertsOpenChange = { alertsOpen = it },
                ) { Text("alert feed") }
            }
        }
        composeRule.waitForIdle()
    }

    private fun press(description: String) = composeRule.onNodeWithContentDescription(description).performClick()
    private fun rail(name: String) = composeRule.onNode(isSelectable() and hasText(name))

    @Test
    fun changingHost_neverDrawsTheOldStacksUnderTheNewName() {
        show()
        composeRule.onNodeWithText("core-stack").assertIsDisplayed()

        composeRule.mainClock.autoAdvance = false
        dashboard.selectHost(nas.id)
        repeat(FRAMES) {
            composeRule.mainClock.advanceTimeByFrame()
            val nasPicked = composeRule.onAllNodes(isSelected() and hasText("nas"))
                .fetchSemanticsNodes().isNotEmpty()
            val coreStack = composeRule.onAllNodesWithText("core-stack").fetchSemanticsNodes().isNotEmpty()
            assertTrue("core's stack under nas", !(nasPicked && coreStack))
        }
        composeRule.mainClock.autoAdvance = true
        composeRule.onNodeWithText("nas-stack").assertIsDisplayed()
    }

    @Test
    fun console_opensOnTheHostTheContainerIsOn() {
        show()
        composeRule.onNodeWithText("core-stack").performClick()
        press("Console, loki")
        assertEquals(listOf(core.id to "a1"), consoles)
    }

    @Test
    fun closedStack_hasNothingToPress() {
        show()
        composeRule.onAllNodesWithContentDescription("Logs, loki").assertCountEquals(0)
        composeRule.onNodeWithText("core-stack").performClick()
        composeRule.onNodeWithContentDescription("Logs, loki").assertIsDisplayed()
        composeRule.onNodeWithText("core-stack").performClick()
        composeRule.onAllNodesWithContentDescription("Logs, loki").assertCountEquals(0)
    }

    @Test
    fun stop_asksInTheRowBeforeItStops() {
        show()
        composeRule.onNodeWithText("core-stack").performClick()
        press("More for loki")
        press("Stop, loki")
        assertNull("only asked so far", repo.lastContainerAction)
        composeRule.onNodeWithText("Cancel").performClick()
        press("More for loki")
        press("Stop, loki")
        press("Stop loki now")
        assertEquals(Triple(core.id, "a1", DockerContainerAction.STOP), repo.lastContainerAction)
    }

    @Test
    fun takeDown_saysWhatItDoesAndAsks() {
        show()
        composeRule.onNodeWithText("core-stack").performClick()
        press("Take down, core-stack")
        composeRule.onNodeWithText("Stops and removes its containers").assertIsDisplayed()
        assertTrue(repo.stackActions.isEmpty())
        press("Take down core-stack now")
        assertEquals(listOf(Triple(core.id, "core-stack", DockerStackAction.DOWN)), repo.stackActions)
    }

    @Test
    fun failedStart_isShownOnItsRowWithTheReason() {
        show()
        composeRule.onNodeWithText("core-stack").performClick()
        repo.failures = mapOf(core.id to TermixApiException.HttpError(httpStatus = 500, message = "port is taken"))
        press("Start, grafana")
        composeRule.onNodeWithText("grafana did not start").assertIsDisplayed()
        composeRule.onNodeWithText("port is taken").assertIsDisplayed()
        repo.failures = emptyMap()
        press("Try again, grafana")
        composeRule.onAllNodesWithText("port is taken").assertCountEquals(0)
    }

    @Test
    fun aStartThatLeavesNothingRunning_isSaidBelowTheRow_alsoOutLoud() {
        val grafana = repo._stacksByHost.value.getValue(core.id).first().containers.last()
        repo._containersByHost.value = mapOf(core.id to listOf(grafana))
        show()
        composeRule.onNodeWithText("core-stack").performClick()
        press("Start, grafana")
        composeRule.onNodeWithText("grafana is not seen running after the start")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    fun failedSave_isShownUnderTheText_whichStays() {
        show()
        composeRule.onNodeWithText("Files").performClick()
        composeRule.onNodeWithText("test.txt").performClick()
        composeRule.onNodeWithContentDescription("Contents of test.txt").performTextReplacement("edited")
        repo.failures = mapOf(core.id to TermixApiException.HttpError(httpStatus = 500, message = "disk full"))
        composeRule.onNodeWithText("Save").performClick()
        composeRule.onNodeWithText("Not saved. disk full").assertIsDisplayed()
        composeRule.onNodeWithText("edited").assertIsDisplayed()

        press("Back")
        composeRule.onNodeWithText("Discard your changes?").assertIsDisplayed()
        composeRule.onNodeWithText("Discard").performClick()
        rail("core").assertIsSelected()
    }

    @Test
    fun folderThatDoesNotOpen_isNamedAndTriedAgain() {
        show()
        repo.lockedFolders = setOf("/locked")
        workspace.browseDirectory("/locked")
        composeRule.onNodeWithText("Files").performClick()
        composeRule.onNodeWithText("Could not open /locked. permission denied").assertIsDisplayed()
        repo.lockedFolders = emptySet()
        composeRule.onNodeWithText("Try again").performClick()
        composeRule.onNodeWithText("/locked").assertIsDisplayed()
    }

    @Test
    fun stacksThatDoNotLoad_canBeTriedAgain() {
        repo._stacksByHost.value = emptyMap()
        repo.refreshFailure = TermixApiException.HttpError(httpStatus = 500, message = "no answer")
        show()
        val loads = dockerLoads(core.id)
        composeRule.onNodeWithText("Try again").performClick()
        composeRule.waitForIdle()
        assertEquals(loads + 1, dockerLoads(core.id))
    }

    @Test
    fun streamButton_isOnlyThereWhileAnotherPcCanBePicked() {
        homelab._hosts.value = listOf(desk.copy(status = HostStatus.ONLINE, os = "windows"))
        canStream = true
        show()
        press("Stream this PC")
        assertEquals(listOf(desk.id), streamed)
        canStream = false
        composeRule.onAllNodesWithContentDescription("Stream this PC").assertCountEquals(0)
    }

    @Test
    fun sleepingHost_offersToWakeIt() {
        show()
        rail("desk").performClick()
        composeRule.onNodeWithText("Wake").assertIsDisplayed()
        composeRule.onAllNodesWithText("Stacks").assertCountEquals(0)
    }

    @Test
    fun wake_asksAgainUntilTheHostIsUp_andThenLoadsIt() {
        show()
        rail("desk").performClick()
        composeRule.onNodeWithText("Wake").assertIsDisplayed()
        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithText("Wake").performClick()
        val before = homelab.dashboardRefreshes
        composeRule.mainClock.advanceTimeBy(6_000L)
        composeRule.onNodeWithText("Waking").assertIsDisplayed()
        assertEquals(desk.id, homelab.wakeDeviceCalledWith?.third)
        assertTrue("the status is asked for while it wakes", homelab.dashboardRefreshes > before)

        composeRule.mainClock.autoAdvance = true
        val loads = dockerLoads(desk.id)
        homelab._hosts.value = listOf(core, nas, desk.copy(status = HostStatus.ONLINE))
        composeRule.onNodeWithText("Stacks").assertIsDisplayed()
        assertEquals("its containers are read once it is up", loads + 1, dockerLoads(desk.id))
    }

    @Test
    fun pressingTheOpenHost_readsItAgain() {
        show()
        val loads = dockerLoads(core.id)
        rail("core").performClick()
        composeRule.waitForIdle()
        assertEquals(loads + 1, dockerLoads(core.id))
    }

    @Test
    fun containersWithoutAStack_haveNoButtonForAllOfThem() {
        val loose = DockerContainer(id = "b1", name = "loose", state = "running")
        repo._containersByHost.value = mapOf(core.id to listOf(loose))
        show()
        composeRule.onNodeWithText(STANDALONE).performClick()
        composeRule.onNodeWithContentDescription("Logs, loose").assertIsDisplayed()
        composeRule.onAllNodesWithContentDescription("Restart, $STANDALONE").assertCountEquals(0)
        composeRule.onAllNodesWithContentDescription("Take down, $STANDALONE").assertCountEquals(0)
    }

    @Test
    fun stackTermixDoesNotManage_offersNoComposeFile() {
        repo._stacksByHost.value = mapOf(core.id to listOf(DockerStack(name = "found", managed = false)))
        show()
        composeRule.onNodeWithText("found").performClick()
        composeRule.onNodeWithContentDescription("Pull, found").assertIsDisplayed()
        composeRule.onAllNodesWithContentDescription("Edit compose, found").assertCountEquals(0)
    }

    @Test
    fun aSavedFileThatWasNotApplied_canBeAppliedLater() {
        val stack = DockerStack(name = "web", managed = true, containers = listOf(running))
        repo._stacksByHost.value = mapOf(core.id to listOf(stack))
        show()
        composeRule.onNodeWithText("web").performClick()
        press("Edit compose, web")
        val slow = CompletableDeferred<Unit>()
        // The file is checked at once; only bringing the stack up is slow.
        repo.beforeReply = { if (repo.stackActions.isNotEmpty()) slow.await() }
        composeRule.onNodeWithText("Apply").performClick()
        press("Back")
        composeRule.onNodeWithText("Applying").assertIsDisplayed()

        repo.failures = mapOf(core.id to TermixApiException.HttpError(httpStatus = 500, message = "no such image"))
        slow.complete(Unit)
        composeRule.onNodeWithText("web did not take the saved file").assertIsDisplayed()

        repo.failures = emptyMap()
        press("Edit compose, web")
        composeRule.onNodeWithText("Apply").performClick()
        composeRule.onNodeWithText("Applied to web").assertIsDisplayed()
        assertEquals(List(2) { DockerStackAction.UP }, repo.stackActions.map { it.third })
    }

    @Test
    fun aFileThatChangedOnTheHost_isShownBeforeItIsApplied() {
        repo._stacksByHost.value = mapOf(core.id to listOf(DockerStack(name = "web", containers = listOf(running))))
        show()
        composeRule.onNodeWithText("web").performClick()
        press("Edit compose, web")
        // Typed and saved here first, so the field counts the text as its own.
        composeRule.onNodeWithContentDescription("Contents of web").performTextReplacement("mine")
        composeRule.onNodeWithText("Save").performClick()
        repo.compose = DockerComposeFile(stackName = "web", content = "theirs")
        composeRule.onNodeWithText("Apply").performClick()
        composeRule.onNodeWithText("theirs").assertIsDisplayed()
        assertEquals("nothing is applied unseen", 0, repo.stackActions.size)
        composeRule.onNodeWithText("Apply").performClick()
        composeRule.onNodeWithText("Applied to web").assertIsDisplayed()
        assertEquals(1, repo.stackActions.size)
    }

    @Test
    fun hostWithoutMetrics_saysSoOnceItAnswered() {
        homelab.hasMetrics = false
        show()
        composeRule.onAllNodesWithText("No data").assertCountEquals(METERS)
    }

    @Test
    fun editor_followsWhatWasTypedInTheOtherWindow() {
        show()
        composeRule.onNodeWithText("Files").performClick()
        composeRule.onNodeWithText("test.txt").performClick()
        val field = composeRule.onNodeWithContentDescription("Contents of test.txt")
        field.performTextReplacement("typed here")
        workspace.pages.edit("typed there")
        composeRule.onNodeWithText("typed there").assertIsDisplayed()
        field.performTextReplacement("typed there, then here")
        assertEquals("typed there, then here", (workspace.uiState.value.page as WorkspacePage.Editor).draft)
    }

    private fun dockerLoads(hostId: Long): Int = repo.dockerLoads.count { it == hostId }

    @Test
    fun alerts_areTheFirstItemOfTheRail() {
        show()
        rail("Alerts").performClick()
        composeRule.onNodeWithText("alert feed").assertIsDisplayed()
        rail("Alerts").assertIsSelected()
        rail("core").performClick()
        composeRule.onAllNodesWithText("alert feed").assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "w400dp-h800dp")
    fun narrow_showsTheListThenTheHostThenTheListAgain() {
        show()
        composeRule.onAllNodesWithText("core-stack").assertCountEquals(0)
        rail("core").performClick()
        composeRule.onNodeWithText("core-stack").assertIsDisplayed()
        composeRule.onNodeWithText("All hosts").performClick()
        composeRule.onAllNodesWithText("core-stack").assertCountEquals(0)
        rail("nas").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w400dp-h800dp")
    fun narrow_openingTheAlertsFromTheDockShowsThem_everyTime() {
        show()
        repeat(2) {
            alertsOpen = true
            composeRule.onNodeWithText("alert feed").assertIsDisplayed()
            composeRule.onNodeWithText("All hosts").performClick()
            composeRule.onAllNodesWithText("alert feed").assertCountEquals(0)
        }
    }

    private companion object {
        const val FRAMES = 6
        const val METERS = 3
    }
    @Test
    fun openDesktop_isAVisibleControlOnAHostThatOffersIt() {
        val edge = TermixHost(
            id = 4L,
            name = "edge-pc",
            ip = "192.0.2.40",
            status = HostStatus.ONLINE,
            pluginSettings = HostPluginSettings(SelkiesHostSettings(enableSelkies = true)),
        )
        homelab._hosts.value = listOf(core, nas, desk, edge)
        show()
        composeRule.runOnIdle { dashboard.selectHost(edge.id) }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Open desktop").assertIsDisplayed().performClick()
        assertEquals(listOf(edge.id), desktops)
        // A host without the desktop plugin has no such control.
        composeRule.runOnIdle { dashboard.selectHost(core.id) }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Open desktop").assertDoesNotExist()
    }

}
