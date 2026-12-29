package com.onyxlens.helix.ui.tree

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.onyxlens.helix.DetachedPanelActivity
import com.onyxlens.helix.DetachedStreamCloseGuard
import com.onyxlens.helix.TestSite
import com.onyxlens.helix.core.model.AlertSeverity
import com.onyxlens.helix.core.model.AlertSource
import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.core.model.ClipboardSource
import com.onyxlens.helix.core.model.ClipboardSyncState
import com.onyxlens.helix.core.model.DockerContainer
import com.onyxlens.helix.core.model.DockerContainerAction
import com.onyxlens.helix.core.model.DockerStack
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.LiveHostMetrics
import com.onyxlens.helix.core.model.MonitoringAlert
import com.onyxlens.helix.core.model.MonitoringSnapshot
import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamInputEvent
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.model.TermixApiException
import com.onyxlens.helix.core.model.WolDevice
import com.onyxlens.helix.core.monitoring.MonitoringRepository
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.core.spatial.UsbDeviceDescriptor
import com.onyxlens.helix.house.FakeHouse
import com.onyxlens.helix.house.FakeRoomStore
import com.onyxlens.helix.house.HouseRoom
import com.onyxlens.helix.house.HouseState
import com.onyxlens.helix.house.HouseViewModel
import com.onyxlens.helix.house.lamp
import com.onyxlens.helix.terminal.TerminalBufferRegistry
import com.onyxlens.helix.ui.FakeAuthManager
import com.onyxlens.helix.ui.FakeClipboardBridge
import com.onyxlens.helix.ui.FakeHomelabRepository
import com.onyxlens.helix.ui.FakeMoonlightStreamClient
import com.onyxlens.helix.ui.FakeSpatialProbe
import com.onyxlens.helix.ui.FakeTerminalTransport
import com.onyxlens.helix.ui.FakeWorkspaceTreeRepository
import com.onyxlens.helix.ui.cockpit.EmbeddedMediaHost
import com.onyxlens.helix.ui.cockpit.EmbeddedMediaState
import com.onyxlens.helix.ui.cockpit.HelixMediaHost
import com.onyxlens.helix.ui.cockpit.LocalEmbeddedMediaHost
import com.onyxlens.helix.ui.cockpit.MediaChoice
import com.onyxlens.helix.ui.cockpit.MediaChooserHost
import com.onyxlens.helix.ui.house.LocalHouse
import com.onyxlens.helix.ui.house.LocalHouseEnabled
import com.onyxlens.helix.ui.parts.HelixMenuHost
import com.onyxlens.helix.ui.settings.SettingsField
import com.onyxlens.helix.ui.settings.SettingsPanel
import com.onyxlens.helix.ui.settings.SettingsQuestion
import com.onyxlens.helix.ui.settings.SettingsSection
import com.onyxlens.helix.ui.settings.SettingsState
import com.onyxlens.helix.ui.spatial.trackpadDeckSessionKey
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.DetachedStreamWindow
import com.onyxlens.helix.ui.state.InMemoryDetachedWindowIdStore
import com.onyxlens.helix.ui.state.MonitoringViewModel
import com.onyxlens.helix.ui.state.SpatialViewModel
import com.onyxlens.helix.ui.state.StreamSurface
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.TreeViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The drawn Tree top bar, rows, search, branches, tabs and stream pop-out, wired as the app wires them. */
@Suppress("LargeClass") // One harness and the wired Tree acceptance cases share its fakes.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1200dp-h900dp")
class TreeRedesignTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    init {
        TestSite.apply()
    }

    private val desktop = TermixHost(
        id = 20L, name = "desktop", ip = "192.0.2.20", status = HostStatus.ONLINE, os = "windows",
    )
    private val core = TermixHost(
        id = 10L, name = "core", ip = "192.0.2.10", status = HostStatus.ONLINE, tags = listOf("docker"),
    )
    private val rooms = listOf(
        HouseRoom("living", "Living room", listOf(lamp("ceiling", 80), lamp("shelf", 40))),
        HouseRoom("den", "Den", listOf(lamp("desk", 0))),
    )

    private class Shown(
        val repo: FakeWorkspaceTreeRepository,
        val homelab: FakeHomelabRepository,
        val auth: FakeAuthManager,
        val clipboard: FakeClipboardBridge,
        val streamClient: FakeMoonlightStreamClient,
        val tree: TreeViewModel,
        val terminal: TerminalViewModel,
        val dashboard: DashboardViewModel,
        val stream: StreamViewModel,
        val spatial: SpatialViewModel,
        val house: HouseViewModel?,
        val media: MediaChooserHost?,
        val detaches: MutableList<String>,
        val windows: MutableList<Long>,
        val detachedSettings: SettingsState,
        val trackpadRequests: List<Int>,
        val fullSpaceRequests: List<Int>,
        val homeSpaceRequests: List<Int>,
    )

    @Suppress("LongMethod", "CyclomaticComplexMethod") // One harness wires every Tree dependency.
    private fun show(
        hosts: List<TermixHost> = listOf(desktop, core),
        xrPresent: Boolean = false,
        glasses: Boolean = false,
        monitoringRepo: MonitoringRepository? = null,
        houseEnabled: Boolean = true,
        houseClient: Boolean = houseEnabled,
        houseUnreachable: String? = null,
        youtube: Boolean = true,
        mediaChooser: Boolean = true,
        renderDetachedWindow: Boolean = false,
        detachedSettingsBefore: (SettingsState) -> Unit = {},
        beforeShow: (Shown) -> Unit = {},
    ): Shown {
        val probe = FakeSpatialProbe(
            xrPresent = xrPresent,
            usbDevices = if (glasses) listOf(UsbDeviceDescriptor(0x371A, 0x0101, "URXR")) else emptyList(),
        )
        val detector = DisplayBackendDetector(probe)
        val spatial = SpatialViewModel(detector).apply { detectDisplayBackend() }
        if (glasses) spatial.setTrackpadDismissed(trackpadDeckSessionKey(spatial.uiState.value))
        val auth = FakeAuthManager().apply { _sessionState.value = AuthSessionState(isAuthenticated = true) }
        val homelab = FakeHomelabRepository().apply { _hosts.value = hosts }
        val repo = FakeWorkspaceTreeRepository()
        val tree = TreeViewModel(repo)
        val dashboard = DashboardViewModel(
            authManager = auth,
            repository = homelab,
            displayBackendDetector = detector,
            monitoringRepository = monitoringRepo,
        )
        val terminal = TerminalViewModel(
            FakeTerminalTransport(),
            FakeWorkspaceTreeRepository(),
            TerminalBufferRegistry(composeRule.activity.lifecycleScope),
        )
        val streamClient = FakeMoonlightStreamClient()
        val clipboard = FakeClipboardBridge()
        val stream = StreamViewModel(streamClient, clipboard)
        val house = if (houseClient) {
            val source = FakeHouse(rooms).apply {
                if (houseUnreachable != null) state.value = HouseState.Unreachable(reason = houseUnreachable)
            }
            HouseViewModel(source, flowOf(true), FakeRoomStore())
        } else {
            null
        }
        val media = if (mediaChooser) {
            MediaChooserHost(
                plezy = StubMediaHost("plezy", true),
                youtube = if (youtube) StubMediaHost("youtube", true) else null,
                helix = StubMediaHost("helix", false),
            )
        } else {
            null
        }
        val detaches = mutableListOf<String>()
        val windows = mutableListOf<Long>()
        val detachedSettings = SettingsState()
        detachedSettingsBefore(detachedSettings)
        val trackpadRequests = mutableListOf<Int>()
        val fullSpaceRequests = mutableListOf<Int>()
        val homeSpaceRequests = mutableListOf<Int>()
        val shown = Shown(
            repo, homelab, auth, clipboard, streamClient, tree, terminal, dashboard, stream, spatial, house, media,
            detaches, windows, detachedSettings, trackpadRequests, fullSpaceRequests, homeSpaceRequests,
        )
        beforeShow(shown)
        val monitoring = monitoringRepo?.let { MonitoringViewModel(it) }
        composeRule.setContent {
            CompositionLocalProvider(
                LocalHouseEnabled provides houseEnabled,
                LocalHouse provides house,
                LocalEmbeddedMediaHost provides (media ?: HelixMediaHost),
            ) {
                HelixTheme {
                    HelixMenuHost {
                        Row(Modifier.fillMaxSize()) {
                            Box(Modifier.weight(1f).fillMaxHeight()) {
                                HelixTreeApp(
                                    dashboardViewModel = dashboard,
                                    terminalViewModel = terminal,
                                    streamViewModel = stream,
                                    spatialViewModel = spatial,
                                    treeViewModel = tree,
                                    onDetachWindow = { panelId ->
                                        detaches += panelId
                                        if (panelId == DetachedPanelActivity.PANEL_STREAM) {
                                            windows += DetachedStreamWindow.attach()
                                        }
                                    },
                                    onRequestFullSpace = { fullSpaceRequests += 1 },
                                    onRequestHomeSpace = { homeSpaceRequests += 1 },
                                    monitoringViewModel = monitoring,
                                    onOpenTrackpad = { trackpadRequests += 1 },
                                )
                            }
                            DetachedWindowHarness(
                                render = renderDetachedWindow,
                                tree = tree,
                                dashboard = dashboard,
                                stream = stream,
                                settings = detachedSettings,
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        return shown
    }

    @Suppress("FunctionNaming")
    @Composable
    private fun DetachedWindowHarness(
        render: Boolean,
        tree: TreeViewModel,
        dashboard: DashboardViewModel,
        stream: StreamViewModel,
        settings: SettingsState,
    ) {
        if (!render) return
        Box(Modifier.width(400.dp).fillMaxHeight()) {
            val treeState by tree.uiState.collectAsStateWithLifecycle()
            val surface = treeState.streamSurface
            if (surface is StreamSurface.DetachedWindow) {
                DetachedStreamCloseGuard(settings, surface.windowId) {
                    DetachedStreamWindow.closed(surface.windowId)
                }
                if (settings.isOpen) SettingsPanel(dashboard, stream, settings)
            }
        }
    }

    private fun openMenu() {
        composeRule.onNodeWithContentDescription("Menu").performClick()
        composeRule.waitForIdle()
    }

    private fun openMenuItem(label: String) {
        openMenu()
        composeRule.onNodeWithText(label).performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun picker_showsTheStreamPcWithItsRealState_andSelectingAnotherChangesTheStream() {
        val s = show {
            it.homelab._liveMetricsByHost.value = mapOf(
                desktop.id to LiveHostMetrics(hostId = desktop.id, cpuPercent = 8.0, diskPercent = 42.0),
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Stream PC").assert(hasText("desktop, 8% load"))

        composeRule.onNodeWithContentDescription("Stream PC").performClick()
        composeRule.onNodeWithContentDescription("Stream from desktop").assertExists()
        composeRule.onNodeWithContentDescription("Stream from core").performClick()
        composeRule.waitForIdle()

        assertEquals(core.id, s.stream.uiState.value.selectedHost?.id)
        composeRule.onNodeWithContentDescription("Stream PC").assert(hasText("core, Online"))
    }

    @Test
    fun picker_withNoHosts_saysSo_andRefreshIsAWorkingControl() {
        val s = show(hosts = emptyList())
        composeRule.onNodeWithContentDescription("Stream PC").assert(hasText("No PCs to stream from"))

        composeRule.onNodeWithContentDescription("Stream PC").performClick()
        composeRule.onNodeWithText("Refresh PCs").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertTrue(s.homelab.dashboardRefreshes > 0)
    }

    @Test
    fun alerts_showsTheSharedCount_andOpensTheAlertsTab() {
        val snapshot = MonitoringSnapshot(
            alerts = listOf(
                MonitoringAlert("a1", AlertSource.GRAFANA, AlertSeverity.WARNING, "One", ""),
                MonitoringAlert("a2", AlertSource.GRAFANA, AlertSeverity.WARNING, "Two", ""),
            ),
            lastUpdatedEpochMs = 1L,
        )
        val monitoring = object : MonitoringRepository {
            override val snapshot = MutableStateFlow(snapshot)
            override val isLoading = MutableStateFlow(false)
            override suspend fun refresh(hosts: List<TermixHost>, wolDevices: List<WolDevice>) =
                Result.success(snapshot)
            override fun clearData() = Unit
        }
        val s = show(monitoringRepo = monitoring)
        composeRule.onNodeWithText("2 alerts").assertExists()

        composeRule.onNodeWithContentDescription("Alerts").performClick()
        composeRule.waitForIdle()
        assertEquals(TabKind.ALERTS, s.tree.uiState.value.tabs.active?.kind)
        composeRule.onNodeWithContentDescription("Close Alerts").assertExists()
    }

    @Test
    fun theMenu_listsEveryItem_andRunsItsActions() {
        val s = show(glasses = true)
        openMenu()
        for (label in listOf(
            "Refresh everything", "Snippets", "Switch to Full Space", "Recenter", "Use phone as trackpad",
            "Hide the tree", "Detach terminal", "Detach tree", "Detach stream", "Settings", "Sign out",
        )) {
            composeRule.onNodeWithText(label).assertExists()
        }
        composeRule.onNodeWithText("Detach stream").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(DetachedPanelActivity.PANEL_STREAM), s.detaches)
        assertTrue(s.tree.uiState.value.streamDetached)

        openMenu()
        composeRule.onNodeWithText("Use phone as trackpad").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(1), s.trackpadRequests)

        openMenu()
        composeRule.onNodeWithText("Switch to Full Space").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(1), s.fullSpaceRequests)

        val before = s.spatial.uiState.value.recenterEpochMs
        openMenuItem("Recenter")
        assertTrue(s.spatial.uiState.value.recenterEpochMs > before)

        openMenuItem("Snippets")
        assertEquals(TabKind.SNIPPETS, s.tree.uiState.value.tabs.active?.kind)
    }

    @Test
    fun phoneMenu_hasNoDeadFullSpaceActions() {
        show()
        openMenu()
        composeRule.onNodeWithText("Refresh everything").assertExists()
        composeRule.onNodeWithText("Hide the tree").assertExists()
        composeRule.onNodeWithText("Switch to Full Space").assertDoesNotExist()
        composeRule.onNodeWithText("Recenter").assertDoesNotExist()
    }

    @Test
    fun androidXrHomeSpaceMenu_keepsTheFullSpaceActions() {
        show(xrPresent = true)
        openMenu()
        composeRule.onNodeWithText("Switch to Full Space").assertExists()
        composeRule.onNodeWithText("Recenter").assertExists()
    }

    @Test
    fun fullSpaceMenu_showsThePanelToggles_andSwitchesBackToHomeSpace() {
        var detaches = mutableListOf<String>()
        var homeRequests = 0
        composeRule.setContent {
            HelixTheme {
                HelixMenuHost {
                    TreeTopBar(
                        hostName = null,
                        hostState = null,
                        hostOptions = emptyList(),
                        hostSummary = { "" },
                        hostsLoading = false,
                        hostsFailed = false,
                        selectedHost = null,
                        onPickHost = {},
                        onRefreshHosts = {},
                        alertCount = 0,
                        onAlerts = {},
                        inFullSpace = true,
                        isXr = true,
                        treeVisible = true,
                        tabsVisible = true,
                        canDetach = false,
                        canUseTrackpad = false,
                        onRefresh = {},
                        onSnippets = {},
                        onSwitchSpace = { homeRequests += 1 },
                        onRecenter = {},
                        onTrackpad = {},
                        onToggleTree = {},
                        onToggleTabs = {},
                        onDetach = { detaches += it },
                        onSettings = {},
                        onSignOut = {},
                    )
                }
            }
        }
        openMenu()
        composeRule.onNodeWithText("Switch to Home Space").assertExists()
        composeRule.onNodeWithText("Hide tabs").assertExists()
        composeRule.onNodeWithText("Detach stream").assertDoesNotExist()
        composeRule.onNodeWithText("Switch to Home Space").performClick()
        composeRule.waitForIdle()
        assertEquals(1, homeRequests)
    }

    @Test
    fun hideTree_inHomeSpace_keepsTheBar_andShowTreeBringsThePaneBack() {
        val s = show(xrPresent = true)
        composeRule.onNodeWithText("Find a host or container").assertExists()
        openMenuItem("Settings")
        assertTrue("tabs=${s.tree.uiState.value.tabs}", s.tree.uiState.value.tabs.active?.kind == TabKind.SETTINGS)

        openMenuItem("Hide the tree")
        assertFalse(s.tree.uiState.value.treeVisible)
        composeRule.onNodeWithContentDescription("Stream PC").assertExists()
        composeRule.onNodeWithText("Find a host or container").assertDoesNotExist()
        assertTrue("tabs=${s.tree.uiState.value.tabs}", s.tree.uiState.value.tabs.active?.kind == TabKind.SETTINGS)
        composeRule.onNodeWithContentDescription("Close Settings").assertExists()

        openMenuItem("Show the tree")
        assertTrue(s.tree.uiState.value.treeVisible)
        composeRule.onNodeWithText("Find a host or container").assertExists()
    }

    @Test
    fun signOut_asksOnceInPlace_cancelsAndThenSignsOut() {
        val s = show(beforeShow = {
            it.tree.openTab(desktop.streamTab())
            it.streamClient._state.value = StreamConnectionState(
                status = StreamConnectionStatus.Connected,
                activeTransport = StreamTransportMode.DIRECT_UDP,
                targetHostIp = desktop.ip,
                session = StreamConfig(hostIp = desktop.ip, hostName = desktop.name, start = 1),
            )
        })
        openMenu()
        composeRule.onNodeWithText("Sign out").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Sign out of Helix?").assertExists()
        composeRule.onNodeWithText(
            "This ends the stream and closes the terminals. Text that is not saved is lost, in every window.",
        ).assertExists()
        assertFalse(s.auth.signOutCalled)

        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Sign out of Helix?").assertDoesNotExist()
        composeRule.onNodeWithText("Settings").assertExists()
        assertTrue(s.tree.uiState.value.tabs.tabs.isNotEmpty())

        composeRule.onNodeWithText("Sign out").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Sign out").performClick()
        composeRule.waitForIdle()
        assertTrue(s.auth.signOutCalled)
        assertTrue(s.streamClient.disconnects >= 1)
        assertTrue(s.tree.uiState.value.tabs.tabs.isEmpty())
        composeRule.onNodeWithText("Sign in with passkey").assertExists()
    }

    @Test
    fun rows_showRealOneLineStateText_andTheirOwnMenusRunTheActions() {
        val stack = DockerStack(name = "media", serviceCount = 2, runningCount = 1)
        val web = DockerContainer(id = "c1", name = "web", image = "img", state = "running", stackName = "media")
        val db = DockerContainer(id = "c2", name = "db", image = "img", state = "exited", stackName = "media")
        val s = show(beforeShow = {
            it.repo._stacksByHost.value = mapOf(core.id to listOf(stack))
            it.repo._containersByHost.value = mapOf(core.id to listOf(web, db))
            it.homelab._liveMetricsByHost.value = mapOf(
                desktop.id to LiveHostMetrics(hostId = desktop.id, cpuPercent = 8.0, diskPercent = 40.0),
            )
            it.tree.toggleExpanded(hostKey(core.id))
            it.tree.toggleExpanded(stackKey(core.id, "media"))
        })
        composeRule.waitForIdle()
        composeRule.onNodeWithText("8% load").assertExists()
        composeRule.onNodeWithText("1 stopped").assertExists()
        composeRule.onNodeWithText("Stopped").assertExists()

        composeRule.onNodeWithContentDescription("Actions for db").performClick()
        composeRule.onNodeWithText("Logs").assertExists()
        composeRule.onNodeWithText("Start").performClick()
        composeRule.waitForIdle()
        assertEquals(Triple(core.id, "c2", DockerContainerAction.START), s.repo.lastContainerAction)
        composeRule.onNodeWithText("Stopped").assertExists()

        composeRule.onNodeWithContentDescription("Actions for web").performClick()
        composeRule.onNodeWithText("Console").assertExists()
        composeRule.onNodeWithText("Logs").assertExists()
        composeRule.onNodeWithText("Restart").assertExists()
        composeRule.onNodeWithText("Stop").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Stop container \"web\"?").assertExists()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Stop container \"web\"?").assertDoesNotExist()
        assertNull(s.repo.lastContainerAction?.takeIf { it.third == DockerContainerAction.STOP })

        composeRule.onNodeWithContentDescription("Actions for web").performClick()
        composeRule.onNodeWithText("Stop").performClick()
        composeRule.onNodeWithText("Stop").performClick()
        composeRule.waitForIdle()
        assertEquals(Triple(core.id, "c1", DockerContainerAction.STOP), s.repo.lastContainerAction)

        composeRule.onNodeWithContentDescription("Actions for media").performClick()
        for (label in listOf("Start or update", "Restart all", "Pull images", "Take down", "Refresh")) {
            composeRule.onNodeWithText(label).assertExists()
        }
        composeRule.onNodeWithText("Take down").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(
            "Run docker compose down for stack \"media\"? This stops and removes its containers.",
        ).assertExists()
        composeRule.onNodeWithText("Cancel").performClick()

        composeRule.onNodeWithContentDescription("Actions for core").performClick()
        for (label in listOf("Terminal", "Files", "Metrics", "Stream this PC", "Snippets", "Refresh")) {
            composeRule.onNodeWithText(label).assertExists()
        }
        composeRule.onNodeWithText("Terminal").performClick()
        composeRule.waitForIdle()
        assertEquals(TabKind.TERMINAL, s.tree.uiState.value.tabs.active?.kind)
    }

    @Test
    fun refusedRowAction_keepsTheRealState_andShowsTheReasonInABanner() {
        val stack = DockerStack(name = "media", serviceCount = 1, runningCount = 0)
        val db = DockerContainer(id = "c2", name = "db", image = "img", state = "exited", stackName = "media")
        val s = show(beforeShow = {
            it.repo._stacksByHost.value = mapOf(core.id to listOf(stack))
            it.repo._containersByHost.value = mapOf(core.id to listOf(db))
            it.tree.toggleExpanded(hostKey(core.id))
            it.tree.toggleExpanded(stackKey(core.id, "media"))
        })
        composeRule.waitForIdle()
        s.repo.failures = mapOf(core.id to TermixApiException.HttpError(httpStatus = 500, message = "refused by host"))
        composeRule.onNodeWithContentDescription("Actions for db").performClick()
        composeRule.onNodeWithText("Start").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Stopped").assertExists()
        composeRule.onAllNodesWithText("start failed: refused by host").assertCountEquals(1)
    }

    @Test
    fun hideTree_withAPendingRowQuestion_cancelsIt_andShowTreeIsClean() {
        val stack = DockerStack(name = "media", serviceCount = 1, runningCount = 1)
        val web = DockerContainer(id = "c1", name = "web", image = "img", state = "running", stackName = "media")
        val s = show(xrPresent = true, beforeShow = {
            it.repo._stacksByHost.value = mapOf(core.id to listOf(stack))
            it.repo._containersByHost.value = mapOf(core.id to listOf(web))
            it.tree.toggleExpanded(hostKey(core.id))
            it.tree.toggleExpanded(stackKey(core.id, "media"))
        })
        composeRule.onNodeWithContentDescription("Actions for web").performClick()
        composeRule.onNodeWithText("Stop").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Stop container \"web\"?").assertExists()

        openMenuItem("Hide the tree")
        composeRule.onNodeWithText("Stop container \"web\"?").assertDoesNotExist()
        openMenuItem("Show the tree")
        composeRule.onNodeWithText("Stop container \"web\"?").assertDoesNotExist()
        composeRule.onNodeWithText("web").assertExists()
        assertNull(s.repo.lastContainerAction)
    }

    @Test
    fun emptyLoadingAndFailedHostRead_showClearStates() {
        val s = show(hosts = emptyList())
        composeRule.onNodeWithText("No hosts yet. Check the Termix session.").assertExists()

        s.homelab._isLoading.value = true
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithText("Checking").fetchSemanticsNodes().isNotEmpty())

        s.homelab._isLoading.value = false
        s.homelab._lastError.value = TermixApiException.NotConfigured()
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Stream PC").assert(hasText("Couldn't read the PCs"))
        composeRule.onNodeWithText("Can't reach Termix").assertExists()
        assertTrue(
            composeRule.onAllNodesWithText("Connect to Termix in Settings to load hosts and files")
                .fetchSemanticsNodes().isNotEmpty(),
        )
    }

    @Test
    fun hostWithNoChildren_opensOnAClick() {
        val s = show(hosts = listOf(core), beforeShow = { })
        composeRule.onNode(isSelectable() and hasText("core")).performClick()
        composeRule.waitForIdle()
        assertTrue(core.id in s.repo.dockerLoads)
    }

    @Test
    fun search_matchesLoadedContainersRoomsAndMedia_andAutoExpands() {
        val stack = DockerStack(name = "media", serviceCount = 1, runningCount = 1)
        val web = DockerContainer(id = "c1", name = "web", image = "img", state = "running", stackName = "media")
        show(beforeShow = {
            it.repo._stacksByHost.value = mapOf(core.id to listOf(stack))
            it.repo._containersByHost.value = mapOf(core.id to listOf(web))
        })
        val field = composeRule.onNode(hasSetTextAction())
        field.performTextInput("web")
        composeRule.waitForIdle()
        composeRule.onNode(isSelectable() and hasText("web")).assertExists()
        composeRule.onNode(isSelectable() and hasText("House")).assertDoesNotExist()

        field.performTextReplacement("living")
        composeRule.waitForIdle()
        composeRule.onNode(isSelectable() and hasText("House")).assertExists()
        composeRule.onNode(isSelectable() and hasText("Living room")).assertExists()
        composeRule.onNode(isSelectable() and hasText("web")).assertDoesNotExist()

        field.performTextReplacement("plezy")
        composeRule.waitForIdle()
        composeRule.onNode(isSelectable() and hasText("Media")).assertExists()
        composeRule.onNode(isSelectable() and hasText("Plezy")).assertExists()
        composeRule.onNode(isSelectable() and hasText("Living room")).assertDoesNotExist()

        field.performTextReplacement("nope")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Nothing matches nope").assertExists()
    }

    @Test
    fun houseRow_showsTheWholeHouseLine_andARoomOpensTheHouseTabAtIt() {
        val s = show()
        composeRule.onNodeWithText("2 lights on").assertExists()
        composeRule.onNode(isSelectable() and hasText("House")).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Living room").assertExists()
        composeRule.onNode(isSelectable() and hasText("Living room")).performClick()
        composeRule.waitForIdle()
        assertEquals(TabKind.HOUSE, s.tree.uiState.value.tabs.active?.kind)
        assertEquals("living", s.house?.uiState?.value?.pickedRoomId)
    }

    @Test
    fun mediaRow_listsTheBuildsSources_andASourceOpensMediaAtIt() {
        val s = show(youtube = false)
        composeRule.onNode(isSelectable() and hasText("Media")).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Plezy").assertExists()
        composeRule.onNodeWithText("Spotify").assertExists()
        composeRule.onNodeWithText("YouTube").assertDoesNotExist()
        composeRule.onNode(isSelectable() and hasText("Plezy")).performClick()
        composeRule.waitForIdle()
        assertEquals(TabKind.MEDIA, s.tree.uiState.value.tabs.active?.kind)
        assertEquals(MediaChoice.PLEZY, s.media?.choice)
    }

    @Test
    fun houseNotConnected_showsItsState_andTheHousePageIsReachable() {
        val s = show(houseEnabled = true, houseClient = false)
        composeRule.onNodeWithText("not connected").assertExists()
        composeRule.onNode(isSelectable() and hasText("House")).performClick()
        composeRule.waitForIdle()
        assertEquals(TabKind.HOUSE, s.tree.uiState.value.tabs.active?.kind)
        composeRule.onNodeWithText("House is not connected yet").assertExists()
    }

    @Test
    fun houseDisabled_showsNoHouseRow_andControllerCannotOpenHouseTab() {
        val s = show(houseEnabled = false)
        composeRule.onNodeWithText("House").assertDoesNotExist()
        val controller = TreeController(
            tree = s.tree,
            terminal = s.terminal,
            stream = s.stream,
            dashboard = s.dashboard,
            houseEnabled = false,
        )
        val row = TreeRow(
            node = TreeNode.House("not connected", roomCount = 0),
            depth = 0,
            expandable = false,
            expanded = false,
            stateText = "not connected",
        )
        val room = TreeRow(
            node = TreeNode.Room("living", "Living room", "Lights off"),
            depth = 1,
            expandable = false,
            expanded = false,
            stateText = "Lights off",
        )
        assertFalse(controller.tap(row))
        assertFalse(controller.tap(room))
        assertFalse(controller.openGlobal(TabKind.HOUSE))
        assertTrue(s.tree.uiState.value.tabs.tabs.isEmpty())
    }

    @Test
    fun houseUnreachable_showsItsState_andRetryPage() {
        val s = show(houseUnreachable = "offline")
        composeRule.onNodeWithText("Unreachable: offline").assertExists()
        composeRule.onNode(isSelectable() and hasText("House")).performClick()
        composeRule.waitForIdle()
        assertEquals(TabKind.HOUSE, s.tree.uiState.value.tabs.active?.kind)
        composeRule.onNodeWithText("Can't reach the house").assertExists()
    }

    @Test
    fun mediaUnavailable_showsItsState_andTheMediaPageIsReachable() {
        val s = show(mediaChooser = false)
        composeRule.onNodeWithText("unavailable").assertExists()
        composeRule.onNode(isSelectable() and hasText("Media")).performClick()
        composeRule.waitForIdle()
        assertEquals(TabKind.MEDIA, s.tree.uiState.value.tabs.active?.kind)
    }

    @Test
    fun tabs_openAndClose_andTheEmptyTextIsDrawn() {
        val s = show()
        composeRule.onNodeWithText("Pick something on the left to open it here.").assertExists()
        composeRule.runOnIdle { s.tree.openTab(contentTab(TabKind.METRICS, hostId = core.id, hostName = "core")) }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Pick something on the left to open it here.").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Close Metrics · core").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Pick something on the left to open it here.").assertExists()
    }

    @Test
    fun homeSpaceStream_popOutCallsDetach_andDockBackReturnsIt() {
        val s = show(renderDetachedWindow = true, beforeShow = { it.tree.openTab(desktop.streamTab()) })
        composeRule.onNodeWithContentDescription("Pop out stream").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(DetachedPanelActivity.PANEL_STREAM), s.detaches)
        assertTrue(s.tree.uiState.value.streamDetached)
        composeRule.onNodeWithText("desktop is in its own window").assertExists()
        composeRule.onNodeWithText("Dock it back").assertExists().performClick()
        composeRule.waitForIdle()
        assertFalse(s.tree.uiState.value.streamDetached)
        composeRule.onNodeWithText("desktop is in its own window").assertDoesNotExist()
    }

    @Test
    fun closingTheDetachedStreamWindow_returnsItsTabToTheStream() {
        val s = show(beforeShow = {
            it.tree.openTab(desktop.streamTab())
            val id = DetachedStreamWindow.newWindowId()
            it.tree.detachStream(id, desktop.streamTab().id)
            it.windows += id
        })
        composeRule.onNodeWithText("desktop is in its own window").assertExists()
        composeRule.runOnIdle { DetachedStreamWindow.closed(s.windows.single()) }
        composeRule.waitForIdle()
        assertFalse(s.tree.uiState.value.streamDetached)
        composeRule.onNodeWithText("desktop is in its own window").assertDoesNotExist()
    }

    @Test
    fun poppedStream_showsTheSharedReconnectState_andDockStillWorks() {
        val s = show(renderDetachedWindow = true, beforeShow = {
            it.tree.openTab(desktop.streamTab())
            val id = DetachedStreamWindow.newWindowId()
            it.tree.detachStream(id, desktop.streamTab().id)
            it.windows += id
            it.streamClient._state.value = StreamConnectionState(
                status = StreamConnectionStatus.Reconnecting,
                reconnectTry = 2,
                targetHostIp = desktop.ip,
                session = StreamConfig(hostIp = desktop.ip, hostName = desktop.name, start = 1),
            )
        })
        composeRule.onNodeWithText("desktop is in its own window").assertExists()
        composeRule.onNodeWithText("Reconnecting, try 2 of 5").assertExists()
        composeRule.onNodeWithText("Dock it back").performClick()
        composeRule.waitForIdle()
        assertFalse(s.tree.uiState.value.streamDetached)
    }

    @Test
    fun streamingTab_hasKeysAndClipboard_withTheJustNowLine() {
        val s = show(beforeShow = {
            it.tree.openTab(desktop.streamTab())
            it.streamClient._state.value = StreamConnectionState(
                status = StreamConnectionStatus.Connected,
                activeTransport = StreamTransportMode.DIRECT_UDP,
                targetHostIp = desktop.ip,
                session = StreamConfig(hostIp = desktop.ip, hostName = desktop.name, start = 1),
            )
            it.clipboard._state.value = ClipboardSyncState(
                lastSource = ClipboardSource.HOST_REMOTE,
                lastSyncEpochMs = System.currentTimeMillis(),
            )
        })
        composeRule.onNodeWithText("Keys").performClick()
        for (label in listOf("Keyboard", "Windows key", "Alt + Tab", "Ctrl + Shift + Esc")) {
            composeRule.onNodeWithText(label).assertExists()
        }
        composeRule.onNodeWithText("Windows key").performClick()
        composeRule.waitForIdle()
        assertTrue(s.streamClient.sentKeys.isNotEmpty() || s.streamClient.lastSentInput is StreamInputEvent.Key)

        composeRule.onNodeWithText("Clipboard").performClick()
        composeRule.onNodeWithText("Copy from PC").assertExists()
        composeRule.onNodeWithText("Send to PC").assertExists()
        composeRule.onAllNodesWithText("Copied from PC just now").assertCountEquals(1)
    }

    @Test
    fun tabDock_closesDetachedWindow_andClearsDetachedState() {
        val s = show(renderDetachedWindow = true, beforeShow = { it.tree.openTab(desktop.streamTab()) })
        composeRule.onNodeWithContentDescription("Pop out stream").performClick()
        composeRule.waitForIdle()
        val windowId = s.windows.single()
        val requestBefore = DetachedStreamWindow.closeRequests.value
        assertEquals(windowId, s.tree.uiState.value.detachedStreamWindowId)
        composeRule.onNodeWithText("Dock it back").performClick()
        composeRule.waitForIdle()
        assertFalse(s.tree.uiState.value.streamDetached)
        assertEquals(windowId, DetachedStreamWindow.closeRequests.value.windowId)
        assertTrue(DetachedStreamWindow.closeRequests.value.sequence > requestBefore.sequence)
        composeRule.onNodeWithText("desktop is in its own window").assertDoesNotExist()
    }

    @Test
    fun closingAnotherPcsStreamTab_leavesDetachedWindowAndState_thenOwningTabClosesIt() {
        val s = show(renderDetachedWindow = true, beforeShow = {
            it.tree.openTab(core.streamTab())
            it.tree.openTab(desktop.streamTab())
        })
        composeRule.onNodeWithContentDescription("Pop out stream").performClick()
        composeRule.waitForIdle()
        val windowId = s.windows.single()
        val requestBefore = DetachedStreamWindow.closeRequests.value

        composeRule.onNodeWithContentDescription("Close Stream · core").performClick()
        composeRule.waitForIdle()
        assertTrue(s.tree.uiState.value.streamDetached)
        assertEquals(windowId, s.tree.uiState.value.detachedStreamWindowId)
        assertEquals(requestBefore, DetachedStreamWindow.closeRequests.value)
        composeRule.onNodeWithText("desktop is in its own window").assertExists()

        composeRule.onNodeWithContentDescription("Close Stream · desktop").performClick()
        composeRule.waitForIdle()
        assertFalse(s.tree.uiState.value.streamDetached)
        assertEquals(windowId, DetachedStreamWindow.closeRequests.value.windowId)
    }

    @Test
    fun detachedStreamPlaceholder_namesOwner_onAnotherPcsStreamTab() {
        show(renderDetachedWindow = true, beforeShow = {
            it.tree.openTab(core.streamTab())
            it.tree.openTab(desktop.streamTab())
        })
        composeRule.onNodeWithContentDescription("Pop out stream").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Select Stream · core").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("desktop is in its own window").assertExists()
        composeRule.onNodeWithText("core is in its own window").assertDoesNotExist()
    }

    @Test
    fun staleCloseSignal_doesNotClearNewerDetachedWindow() {
        val s = show(beforeShow = {
            it.tree.openTab(desktop.streamTab())
            val id = DetachedStreamWindow.newWindowId()
            it.tree.detachStream(id, desktop.streamTab().id)
            it.windows += id
        })
        val first = s.windows.single()
        composeRule.runOnIdle { DetachedStreamWindow.closed(first) }
        composeRule.waitForIdle()
        assertFalse(s.tree.uiState.value.streamDetached)

        val second = DetachedStreamWindow.newWindowId()
        composeRule.runOnIdle { s.tree.detachStream(second, desktop.streamTab().id) }
        composeRule.waitForIdle()
        assertEquals(second, s.tree.uiState.value.detachedStreamWindowId)

        composeRule.runOnIdle { DetachedStreamWindow.closed(first) }
        composeRule.waitForIdle()
        assertEquals(second, s.tree.uiState.value.detachedStreamWindowId)
        assertTrue(s.tree.uiState.value.streamDetached)

        composeRule.runOnIdle { DetachedStreamWindow.closed(second) }
        composeRule.waitForIdle()
        assertFalse(s.tree.uiState.value.streamDetached)
    }

    @Test
    fun restoredAndFreshWindowIds_neverMatchEachOthersCloseSignals() {
        val restoredId = DetachedStreamWindow.newWindowId() + 100L
        DetachedStreamWindow.attach(savedWindowId = restoredId)
        val freshId = DetachedStreamWindow.newWindowId()
        assertTrue(freshId > restoredId)
        val s = show(
            renderDetachedWindow = true,
            detachedSettingsBefore = { it.typeUnsaved() },
            beforeShow = {
                it.tree.openTab(desktop.streamTab())
                it.tree.detachStream(freshId, desktop.streamTab().id)
                it.windows += freshId
            },
        )
        composeRule.runOnIdle { DetachedStreamWindow.closed(restoredId) }
        composeRule.waitForIdle()
        assertTrue(s.tree.uiState.value.streamDetached)
        assertEquals(freshId, s.tree.uiState.value.detachedStreamWindowId)

        composeRule.runOnIdle { DetachedStreamWindow.requestClose(restoredId) }
        composeRule.waitForIdle()
        assertNull(s.detachedSettings.question)

        composeRule.runOnIdle { DetachedStreamWindow.requestClose(freshId) }
        composeRule.waitForIdle()
        assertEquals(SettingsQuestion.LEAVE, s.detachedSettings.question)
        composeRule.onNodeWithText("Keep editing").performClick()
        composeRule.waitForIdle()
        assertEquals(freshId, s.tree.uiState.value.detachedStreamWindowId)
    }

    @Test
    fun freshProcessAllocatesBeforeRestoredAttach_keepsTreeWindowIdsDistinct() {
        val store = InMemoryDetachedWindowIdStore()
        DetachedStreamWindow.installStore(store)
        val savedId = DetachedStreamWindow.newWindowId()
        DetachedStreamWindow.expect(savedId)
        assertEquals(savedId, DetachedStreamWindow.attach())

        // Fresh process: only the durable high-water mark survives.
        DetachedStreamWindow.installStore(store)
        val s = show(
            renderDetachedWindow = true,
            detachedSettingsBefore = { it.typeUnsaved() },
            beforeShow = { it.tree.openTab(desktop.streamTab()) },
        )
        composeRule.onNodeWithContentDescription("Pop out stream").performClick()
        composeRule.waitForIdle()
        val freshId = s.windows.single()
        assertNotEquals(savedId, freshId)
        assertTrue(freshId > savedId)
        assertEquals(freshId, s.tree.uiState.value.detachedStreamWindowId)

        // The restored old task opens last and keeps its saved id.
        assertEquals(savedId, DetachedStreamWindow.attach(savedWindowId = savedId))
        assertEquals(freshId, s.tree.uiState.value.detachedStreamWindowId)

        composeRule.runOnIdle { DetachedStreamWindow.closed(savedId) }
        composeRule.waitForIdle()
        assertTrue(s.tree.uiState.value.streamDetached)
        assertEquals(freshId, s.tree.uiState.value.detachedStreamWindowId)

        composeRule.runOnIdle { DetachedStreamWindow.requestClose(savedId) }
        composeRule.waitForIdle()
        assertNull(s.detachedSettings.question)

        composeRule.runOnIdle { DetachedStreamWindow.requestClose(freshId) }
        composeRule.waitForIdle()
        assertEquals(SettingsQuestion.LEAVE, s.detachedSettings.question)
        composeRule.onNodeWithText("Keep editing").performClick()
        composeRule.waitForIdle()
        assertEquals(freshId, s.tree.uiState.value.detachedStreamWindowId)
    }

    @Test
    fun freshProcessRestoresBeforeFreshAllocation_keepsTreeWindowIdsDistinct() {
        val store = InMemoryDetachedWindowIdStore()
        DetachedStreamWindow.installStore(store)
        val savedId = DetachedStreamWindow.newWindowId()
        DetachedStreamWindow.expect(savedId)
        assertEquals(savedId, DetachedStreamWindow.attach())

        DetachedStreamWindow.installStore(store)
        assertEquals(savedId, DetachedStreamWindow.attach(savedWindowId = savedId))
        val s = show(
            renderDetachedWindow = true,
            detachedSettingsBefore = { it.typeUnsaved() },
            beforeShow = { it.tree.openTab(desktop.streamTab()) },
        )
        composeRule.onNodeWithContentDescription("Pop out stream").performClick()
        composeRule.waitForIdle()
        val freshId = s.windows.single()
        assertNotEquals(savedId, freshId)
        assertTrue(freshId > savedId)
        assertEquals(freshId, s.tree.uiState.value.detachedStreamWindowId)

        composeRule.runOnIdle { DetachedStreamWindow.closed(savedId) }
        composeRule.waitForIdle()
        assertTrue(s.tree.uiState.value.streamDetached)
        assertEquals(freshId, s.tree.uiState.value.detachedStreamWindowId)

        composeRule.runOnIdle { DetachedStreamWindow.requestClose(savedId) }
        composeRule.waitForIdle()
        assertNull(s.detachedSettings.question)

        composeRule.runOnIdle { DetachedStreamWindow.requestClose(freshId) }
        composeRule.waitForIdle()
        assertEquals(SettingsQuestion.LEAVE, s.detachedSettings.question)
        composeRule.onNodeWithText("Keep editing").performClick()
        composeRule.waitForIdle()
        assertEquals(freshId, s.tree.uiState.value.detachedStreamWindowId)
    }

    @Test
    fun secondDetach_doesNotOpenAnotherWindow_andTerminalStillDetaches() {
        val s = show(beforeShow = { it.tree.openTab(desktop.streamTab()) })
        composeRule.onNodeWithContentDescription("Pop out stream").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(DetachedPanelActivity.PANEL_STREAM), s.detaches)
        val windowId = s.tree.uiState.value.detachedStreamWindowId

        openMenuItem("Detach stream")
        assertEquals(listOf(DetachedPanelActivity.PANEL_STREAM), s.detaches)
        assertEquals(1, s.windows.size)
        assertEquals(windowId, s.tree.uiState.value.detachedStreamWindowId)

        openMenuItem("Detach terminal")
        assertEquals(
            listOf(DetachedPanelActivity.PANEL_STREAM, DetachedPanelActivity.PANEL_TERMINAL),
            s.detaches,
        )
    }

    @Test
    fun mainCloseWithUnsavedSettings_asksInWindow_andKeepsStateUntilLeave() {
        val s = show(
            renderDetachedWindow = true,
            detachedSettingsBefore = { it.typeUnsaved() },
            beforeShow = { it.tree.openTab(desktop.streamTab()) },
        )
        composeRule.onNodeWithContentDescription("Pop out stream").performClick()
        composeRule.waitForIdle()
        val windowId = s.windows.single()
        composeRule.onNodeWithText("Dock it back").performClick()
        composeRule.waitForIdle()

        assertEquals(SettingsQuestion.LEAVE, s.detachedSettings.question)
        composeRule.onNodeWithText("Leave without saving?").assertExists()
        assertEquals(windowId, s.tree.uiState.value.detachedStreamWindowId)
        assertEquals(TYPED, s.detachedSettings.draft(SettingsField.TERMIX))

        composeRule.onNodeWithText("Keep editing").performClick()
        composeRule.waitForIdle()
        assertNull(s.detachedSettings.question)
        assertTrue(s.tree.uiState.value.streamDetached)
        assertEquals(TYPED, s.detachedSettings.draft(SettingsField.TERMIX))

        composeRule.onNodeWithText("Dock it back").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Leave").performClick()
        composeRule.waitForIdle()
        assertFalse(s.tree.uiState.value.streamDetached)
        assertFalse(s.detachedSettings.isOpen)
        assertFalse(s.detachedSettings.hasUnsaved)
    }

    @Test
    fun mainCloseTabWithUnsavedSettings_asksInWindow_andKeepsStateUntilLeave() {
        val s = show(
            renderDetachedWindow = true,
            detachedSettingsBefore = { it.typeUnsaved() },
            beforeShow = { it.tree.openTab(desktop.streamTab()) },
        )
        composeRule.onNodeWithContentDescription("Pop out stream").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Close Stream · desktop").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Leave without saving?").assertExists()
        assertTrue(s.tree.uiState.value.streamDetached)
        assertEquals(TYPED, s.detachedSettings.draft(SettingsField.TERMIX))

        composeRule.onNodeWithText("Keep editing").performClick()
        composeRule.waitForIdle()
        assertNull(s.detachedSettings.question)
        assertTrue(s.tree.uiState.value.streamDetached)

        composeRule.onNodeWithContentDescription("Close Stream · desktop").assertDoesNotExist()
        composeRule.runOnIdle { DetachedStreamWindow.requestClose(s.windows.single()) }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Leave").performClick()
        composeRule.waitForIdle()
        assertFalse(s.tree.uiState.value.streamDetached)
    }

    private fun SettingsState.typeUnsaved() {
        open(SettingsSection.SERVERS)
        type(SettingsField.TERMIX, TYPED, saved = SAVED)
    }

    private class StubMediaHost(override val id: String, private val video: Boolean) : EmbeddedMediaHost {
        override val providesOwnVideoSurface: Boolean get() = video

        @Composable
        override fun isAvailable(): Boolean = true

        @Composable
        override fun hasVideo(): Boolean = false

        @Composable
        override fun Content(state: EmbeddedMediaState, modifier: Modifier) = Text("$id content", modifier)
    }

    private companion object {
        const val TYPED = "https://new.example.com"
        const val SAVED = "https://old.example.com"
    }
}
