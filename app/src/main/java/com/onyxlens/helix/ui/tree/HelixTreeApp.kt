package com.onyxlens.helix.ui.tree

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffold
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.navigation.rememberListDetailPaneScaffoldNavigator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.xr.compose.platform.LocalSpatialCapabilities
import androidx.xr.compose.spatial.Subspace
import androidx.xr.compose.subspace.SpatialPanel
import androidx.xr.compose.subspace.layout.SubspaceModifier
import androidx.xr.compose.subspace.layout.height
import androidx.xr.compose.subspace.layout.movable
import androidx.xr.compose.subspace.layout.offset
import androidx.xr.compose.subspace.layout.resizable
import androidx.xr.compose.subspace.layout.rotate
import androidx.xr.compose.subspace.layout.width
import com.onyxlens.helix.DetachedPanelActivity
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.SnippetExecutionResult
import com.onyxlens.helix.core.model.WolWakeResult
import com.onyxlens.helix.house.HouseLink
import com.onyxlens.helix.ui.auth.AuthScreen
import com.onyxlens.helix.ui.cockpit.HelixMediaHost
import com.onyxlens.helix.ui.cockpit.LocalEmbeddedMediaHost
import com.onyxlens.helix.ui.cockpit.MediaChoice
import com.onyxlens.helix.ui.cockpit.MediaChooserHost
import com.onyxlens.helix.ui.house.LocalHouse
import com.onyxlens.helix.ui.house.LocalHouseEnabled
import com.onyxlens.helix.ui.house.roomSummary
import com.onyxlens.helix.ui.house.wholeHouseLights
import com.onyxlens.helix.ui.parts.HelixMenuHost
import com.onyxlens.helix.ui.parts.onEveryPress
import com.onyxlens.helix.ui.resolveHostStatus
import com.onyxlens.helix.ui.settings.SettingsSection
import com.onyxlens.helix.ui.settings.rememberSettingsState
import com.onyxlens.helix.ui.snippets.snippetResultTitle
import com.onyxlens.helix.ui.spatial.PixelTrackpadDeck
import com.onyxlens.helix.ui.spatial.shouldShowTrackpadDeck
import com.onyxlens.helix.ui.spotify.LocalSpotifyViewModel
import com.onyxlens.helix.ui.spotify.spotifyLine
import com.onyxlens.helix.ui.state.DashboardUiState
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.DesktopViewModel
import com.onyxlens.helix.ui.state.DetachedStreamWindow
import com.onyxlens.helix.ui.state.MonitoringUiState
import com.onyxlens.helix.ui.state.MonitoringViewModel
import com.onyxlens.helix.ui.state.SnippetRun
import com.onyxlens.helix.ui.state.SpatialViewModel
import com.onyxlens.helix.ui.state.StreamSurface
import com.onyxlens.helix.ui.state.StreamViewportState
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.TreeUiState
import com.onyxlens.helix.ui.state.TreeViewModel
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import com.onyxlens.helix.ui.stream.LaunchHosts
import com.onyxlens.helix.ui.stream.isStreamUnderWay
import com.onyxlens.helix.ui.stream.rememberLaunchHosts
import com.onyxlens.helix.ui.stream.settingsInUse
import com.onyxlens.helix.ui.theme.CornerLarge
import com.onyxlens.helix.ui.theme.CornerMedium
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonVariant
import com.onyxlens.helix.ui.theme.HelixError
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixHealthy
import com.onyxlens.helix.ui.theme.HelixPanel
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import com.onyxlens.helix.ui.theme.HelixTextStrong
import com.onyxlens.helix.ui.theme.HelixWarning
import com.onyxlens.helix.ui.workspace.hostSummary
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private const val TREE_WIDTH_DP = 400
private const val HOME_SPACE_GAP_DP = 24
private const val FULL_SPACE_DEFAULT_CENTER_WIDTH_DP = 1280
private const val FULL_SPACE_CENTER_HEIGHT_DP = 780
private const val FULL_SPACE_TREE_WIDTH_DP = 420
private const val FULL_SPACE_POPPED_STREAM_HEIGHT_DP = 560
private const val FULL_SPACE_POPPED_STREAM_Y_DP = 620
private const val FULL_SPACE_SMALL_PANEL_WIDTH_DP = 720
private const val FULL_SPACE_SMALL_PANEL_HEIGHT_DP = 96
private const val FULL_SPACE_PANEL_PADDING_DP = 8
private const val PANEL_DEPTH_Z_DP = 60
private const val POPPED_DEPTH_Z_DP = 40
private const val TREE_YAW_DEGREES = 14f
private const val STREAM_MIN_WIDTH_DP = 1120
private const val STREAM_MAX_WIDTH_DP = 1680
private val FULL_SPACE_SURFACE_COLOR = HelixPanel

/**
 * Whether the Tree layout draws its own banner for a failed Settings save or refresh. Outside Full Space the banner
 * is always above the layout. In Full Space it lives in the Tree panel, or in the tabs panel when the tree is hidden,
 * so only hiding both panels leaves Settings to show it inline.
 */
internal fun treeProblemBannerOnScreen(
    inFullSpace: Boolean,
    treeVisible: Boolean,
    tabsVisible: Boolean,
): Boolean = !inFullSpace || treeVisible || tabsVisible

/** Everything the tree + tab panes need, built once so every host window (main, detached) wires it the same way. */
class TreeWiring(
    val controller: TreeController,
    val env: TabEnv,
    val treePane: @Composable (Modifier, () -> Unit) -> Unit,
    val tabsPane: @Composable (Modifier, (() -> Unit)?) -> Unit,
    /** Shows the settings tab, at a page or as it was left. */
    val openSettings: (SettingsSection?) -> Unit,
    /** A question is waiting on the tab in front. */
    val asks: Boolean,
    /** The PCs from the launch screen, with the shared host status. */
    val launchHosts: LaunchHosts,
    /** Ends the stream and the signed-in Tree state, then signs out. */
    val signOut: () -> Unit,
)

/**
 * Builds the tree/tabs wiring and keeps the tree tabs in sync with the terminal ViewModel's tab list
 * (terminals opened by the trackpad deck or a docker console appear as tabs).
 */
@Composable
fun rememberTreeWiring(
    dashboardViewModel: DashboardViewModel,
    dashboardUiState: DashboardUiState,
    terminalViewModel: TerminalViewModel,
    streamViewModel: StreamViewModel,
    treeViewModel: TreeViewModel,
    treeUiState: TreeUiState,
    monitoringViewModel: MonitoringViewModel?,
    effectiveTabs: TabsState = treeUiState.tabs,
    onToggleStreamPopOut: ((ContentTab) -> Unit)? = null,
    monitoringUiState: MonitoringUiState = MonitoringUiState(),
    onEnsureTabsVisible: (() -> Unit)? = null,
    settingsProblemInBanner: Boolean = true,
    desktopViewModel: DesktopViewModel? = null,
): TreeWiring {
    val houseEnabled = LocalHouseEnabled.current
    val houseViewModel = LocalHouse.current
    val mediaHost = LocalEmbeddedMediaHost.current
    val audioHost = mediaHost as? MediaChooserHost
    val controller = remember(
        treeViewModel, terminalViewModel, streamViewModel, dashboardViewModel, desktopViewModel,
        houseViewModel, mediaHost, houseEnabled,
    ) {
        TreeController(
            treeViewModel,
            terminalViewModel,
            streamViewModel,
            dashboardViewModel,
            desktopViewModel,
            onOpenHouseRoom = { roomId -> houseViewModel?.selectRoom(roomId) },
            onOpenMediaSource = { source -> audioHost?.openSource(source) },
            houseEnabled = houseEnabled,
        )
    }
    val settings = rememberSettingsState()
    val showSettings = {
        controller.openGlobal(TabKind.SETTINGS)
        onEnsureTabsVisible?.invoke()
    }
    val openSettings: (SettingsSection?) -> Unit = { section ->
        settings.open(section)
        showSettings()
    }
    // The tab follows the settings of the window: another layout, Back or a question can have opened or closed them.
    val settingsTab = effectiveTabs.tabs.firstOrNull { it.kind == TabKind.SETTINGS }
    LaunchedEffect(settings.isOpen, settingsTab == null, settings.question) {
        when {
            settings.isOpen && (settingsTab == null || settings.question != null) -> showSettings()
            !settings.isOpen && settingsTab != null -> controller.close(settingsTab)
        }
    }
    val closeTab: (ContentTab) -> Unit = { tab ->
        if (tab.kind == TabKind.SETTINGS) settings.leave() else controller.close(tab)
    }
    val terminalTabs by remember(terminalViewModel) {
        terminalViewModel.uiState.map { it.tabs }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val terminalIds = terminalTabs.map { it.id }
    LaunchedEffect(terminalIds) { treeViewModel.syncTerminalTabs(terminalTabs) }
    val streamUnderWay by remember(streamViewModel) {
        streamViewModel.uiState.map { isStreamUnderWay(it.streamState) }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false)

    val health = dashboardUiState.healthSummary
    val hostUpByKey = monitoringUiState.snapshot.hostUpByKey
    val houseState = houseViewModel?.uiState?.collectSliceWithLifecycle { it }?.value
    val houseBranch = remember(houseEnabled, houseViewModel, houseState) {
        if (!houseEnabled) {
            null
        } else {
            val state = houseState
            val summary = when {
                houseViewModel == null || state == null -> "not connected"
                state.link == HouseLink.CONNECTING -> "Connecting"
                state.link == HouseLink.UNREACHABLE ->
                    state.reason?.takeIf { it.isNotBlank() }?.let { "Unreachable: $it" } ?: "Unreachable"
                state.rooms.isEmpty() -> "No rooms"
                else -> state.wholeHouseLights() ?: "No lights"
            }
            val rooms = if (state?.link == HouseLink.LIVE) {
                state.rooms.map { room ->
                    TreeHouseRoom(room.id, room.name, state.roomSummary(room).text)
                }
            } else {
                emptyList()
            }
            TreeHouseBranch(summary, rooms)
        }
    }
    val spotifyViewModel = LocalSpotifyViewModel.current
    val song = spotifyViewModel?.uiState?.collectSliceWithLifecycle(selector = ::spotifyLine)?.value
    val mediaAvailable = mediaHost.isAvailable()
    val mediaBranch = remember(mediaHost, mediaAvailable, spotifyViewModel, song) {
        val line = song ?: spotifyLine(null)
        val sources = when (mediaHost) {
            is MediaChooserHost -> mediaHost.availableSources().map { choice ->
                TreeMediaSource(
                    choice = choice,
                    name = mediaSourceName(choice),
                    summary = if (choice == MediaChoice.SPOTIFY) line else mediaSourceLine(choice),
                )
            }
            is HelixMediaHost -> if (spotifyViewModel != null) {
                listOf(TreeMediaSource(MediaChoice.SPOTIFY, mediaSourceName(MediaChoice.SPOTIFY), line))
            } else {
                emptyList()
            }
            else -> emptyList()
        }
        TreeMediaBranch(summary = if (mediaAvailable) line else "unavailable", sources = sources)
    }
    val rows = remember(
        dashboardUiState.hosts,
        treeUiState.stacksByHost,
        treeUiState.containersByHost,
        treeUiState.expanded,
        treeUiState.loadingHosts,
        treeUiState.hostFilter,
        dashboardUiState.liveMetrics,
        health,
        hostUpByKey,
        dashboardUiState.wolDevices,
        houseBranch,
        mediaBranch,
    ) {
        treeRows(
            hosts = dashboardUiState.hosts,
            stacksByHost = treeUiState.stacksByHost,
            containersByHost = treeUiState.containersByHost,
            expanded = treeUiState.expanded,
            query = treeUiState.hostFilter,
            hostStatus = { host ->
                resolveHostStatus(host = host, health = health, hostUpByKey = hostUpByKey)
            },
            hostMetrics = { hostId -> dashboardUiState.liveMetrics[hostId] },
            loadingHosts = treeUiState.loadingHosts,
            house = houseBranch,
            media = mediaBranch,
        ).withWakeFor(dashboardUiState.wolDevices)
    }
    val activeTab = effectiveTabs.active
    val activeMediaChoice = audioHost?.choice
    val highlight = remember(activeTab, activeMediaChoice, houseState) {
        buildSet {
            activeTab?.containerId?.let { cid ->
                activeTab.hostId?.let { add(containerKey(it, cid)) }
            }
            activeTab?.takeIf { it.containerId == null }?.hostId?.let { add(hostKey(it)) }
            if (activeTab?.kind == TabKind.HOUSE) {
                val pickedRoom = houseState?.pickedRoomId
                if (pickedRoom != null) add("$HOUSE_KEY:$pickedRoom") else add(HOUSE_KEY)
            }
            if (activeTab?.kind == TabKind.MEDIA) {
                if (activeMediaChoice != null) {
                    add("$MEDIA_KEY:${activeMediaChoice.name}")
                } else {
                    add(MEDIA_KEY)
                }
            }
        }
    }
    val env = TabEnv(
        tree = treeViewModel,
        treeState = treeUiState,
        terminal = terminalViewModel,
        stream = streamViewModel,
        dashboard = dashboardViewModel,
        dashboardState = dashboardUiState,
        onCloseTab = closeTab,
        onShowStream = { controller.select(it.streamTab()) },
        onToggleStreamPopOut = onToggleStreamPopOut,
        monitoring = monitoringViewModel,
        monitoringState = monitoringUiState,
        onOpenHostTerminal = { host ->
            if (controller.openTerminal(host)) {
                onEnsureTabsVisible?.invoke()
            }
        },
        settings = settings,
        onOpenSettings = openSettings,
        settingsProblemInBanner = settingsProblemInBanner,
        desktop = desktopViewModel,
    )
    val treePane: @Composable (Modifier, () -> Unit) -> Unit = { mod, afterOpen ->
        TreePane(
            rows = rows,
            loadingHosts = treeUiState.loadingHosts,
            snippets = dashboardUiState.snippets,
            highlightKeys = highlight,
            onTap = { row ->
                val opened = controller.tap(row)
                if (opened) {
                    onEnsureTabsVisible?.invoke()
                    afterOpen()
                }
            },
            onAction = { node, action ->
                if (controller.perform(node, action)) {
                    onEnsureTabsVisible?.invoke()
                    afterOpen()
                }
            },
            onRunSnippet = if (dashboardUiState.snippetRun is SnippetRun.Running) null else controller::runSnippet,
            modifier = mod,
            filter = treeUiState.hostFilter,
            onFilterChange = treeViewModel::setHostFilter,
            desktopAvailable = desktopViewModel != null,
            houseSelected = activeTab?.kind == TabKind.HOUSE,
            mediaSelected = activeTab?.kind == TabKind.MEDIA,
            hostsLoading = dashboardUiState.isLoading,
            hostError = dashboardUiState.errorMessage,
        )
    }
    val tabsPane: @Composable (Modifier, (() -> Unit)?) -> Unit = { mod, onBack ->
        TabbedContent(
            tabs = effectiveTabs,
            onSelect = controller::select,
            onClose = closeTab,
            onBack = onBack,
            modifier = mod,
            alertCount = monitoringUiState.activeAlertCount,
            hasCriticalAlerts = monitoringUiState.hasCriticalAlerts,
            streamSurface = treeUiState.streamSurface,
            canPopOutStream = !streamUnderWay,
            onToggleStreamPopOut = onToggleStreamPopOut,
            onPivot = { tab, pivot ->
                val hostId = tab.hostId ?: return@TabbedContent
                val host = dashboardUiState.hosts.firstOrNull { it.id == hostId }
                val hostName = host?.displayName ?: tab.title.substringAfter(" · ", tab.title)
                when (pivot) {
                    TabPivotAction.TERMINAL -> {
                        val existing = effectiveTabs.tabs.firstOrNull {
                            it.kind == TabKind.TERMINAL && it.hostId == hostId && it.containerId == null
                        }
                        if (existing != null) controller.select(existing)
                        else if (host != null) controller.openTerminal(host)
                    }
                    TabPivotAction.NEW_SSH -> if (host != null) {
                        controller.openTerminal(host)
                    }
                    TabPivotAction.FILES -> controller.select(contentTab(TabKind.FILES, hostId, hostName))
                    TabPivotAction.METRICS -> controller.select(contentTab(TabKind.METRICS, hostId, hostName))
                    TabPivotAction.STREAM -> host?.let { controller.select(it.streamTab()) }
                    TabPivotAction.LOGS -> {
                        val cid = tab.containerId ?: return@TabbedContent
                        val cname = tab.title.substringAfter(" · ", cid)
                        controller.select(contentTab(TabKind.LOGS, hostId, hostName, cid, cname))
                    }
                    TabPivotAction.DOCKER_CONSOLE -> {
                        val cid = tab.containerId ?: return@TabbedContent
                        val cname = tab.title.substringAfter(" · ", cid)
                        val termId = terminalViewModel.openDockerConsoleTab(hostId, hostName, cid, cname)
                        controller.select(
                            contentTab(
                                TabKind.TERMINAL,
                                hostId = hostId,
                                hostName = hostName,
                                containerName = cname,
                                terminalTabId = termId,
                            ),
                        )
                    }
                }
            },
        ) { tab -> TabPages(tab, effectiveTabs.under, env) }
    }
    val launchHosts = rememberLaunchHosts(
        streamViewModel = streamViewModel,
        dashboardViewModel = dashboardViewModel,
        monitoringViewModel = monitoringViewModel,
        pickHere = false,
    )
    val signOut: () -> Unit = {
        streamViewModel.disconnect()
        treeViewModel.clearForSignOut()
        dashboardViewModel.signOut()
    }
    return TreeWiring(
        controller, env, treePane, tabsPane, openSettings, settings.question != null, launchHosts, signOut,
    )
}

private fun mediaSourceName(choice: MediaChoice): String = when (choice) {
    MediaChoice.PLEZY -> "Plezy"
    MediaChoice.YOUTUBE -> "YouTube"
    MediaChoice.SPOTIFY -> "Spotify"
}

private fun mediaSourceLine(choice: MediaChoice): String = when (choice) {
    MediaChoice.PLEZY -> "Movies and shows"
    MediaChoice.YOUTUBE -> "Videos"
    MediaChoice.SPOTIFY -> ""
}

/**
 * Concept A root: sign-in gate, then the connection tree plus tabbed content in one of three layouts
 * (phone/tablet list-detail, XR Home Space split panel, XR Full Space spatial panels).
 */
@Suppress("FunctionNaming", "CyclomaticComplexMethod", "LongMethod") // Compose UI conventions; one layout root.
@Composable
fun HelixTreeApp(
    dashboardViewModel: DashboardViewModel,
    terminalViewModel: TerminalViewModel,
    streamViewModel: StreamViewModel,
    spatialViewModel: SpatialViewModel,
    treeViewModel: TreeViewModel,
    onDetachWindow: (String) -> Unit,
    onRequestFullSpace: () -> Unit,
    onRequestHomeSpace: () -> Unit,
    monitoringViewModel: MonitoringViewModel?,
    modifier: Modifier = Modifier,
    initialPanelId: String? = null,
    onOpenTrackpad: (() -> Unit)? = null,
    desktopViewModel: DesktopViewModel? = null,
) {
    val dashboardUiState by dashboardViewModel.uiState.collectAsStateWithLifecycle()
    val spatialUiState by spatialViewModel.uiState.collectAsStateWithLifecycle()
    val treeUiState by treeViewModel.uiState.collectAsStateWithLifecycle()
    val monitoringUiState = monitoringViewModel?.uiState?.collectAsStateWithLifecycle()?.value
        ?: MonitoringUiState()
    val streamViewport by streamViewModel.uiState.collectSliceWithLifecycle { it.toViewportState() }
    val terminalTabs by remember(terminalViewModel) {
        terminalViewModel.uiState.map { it.tabs }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = emptyList())

    // Sign-in stays the entry gate.
    if (!dashboardUiState.authState.isAuthenticated) {
        AuthScreen(
            config = dashboardUiState.authState.config,
            isLoading = dashboardUiState.isLoading,
            errorMessage = dashboardUiState.errorMessage,
            onSignIn = { dashboardViewModel.signInWithPasskey() },
            onSaveServers = dashboardViewModel::updateAuthentikConfig,
            modifier = modifier,
        )
        return
    }

    // Glasses attached: the phone is the trackpad. Backing out is remembered against the glasses session, so
    // the cockpit stays put until a new attach or presentation instead of flipping back on recomposition.
    if (shouldShowTrackpadDeck(spatialUiState, spatialUiState.dismissedTrackpadKey)) {
        PixelTrackpadDeck(
            streamViewModel = streamViewModel,
            terminalViewModel = terminalViewModel,
            dashboardViewModel = dashboardViewModel,
            spatialViewModel = spatialViewModel,
        )
        return
    }

    val inFullSpace = LocalSpatialCapabilities.current.isSpatialUiEnabled
    // Synchronous frame-1 active-stream auto-focus (PANELS -> TREE) so SurfaceView attachSurface
    // runs without a 1-frame null detach. Only for the switch itself, or no other tab could be opened.
    val effectiveTabs = if (treeUiState.streamFocusPending) {
        resolveEffectiveTreeTabs(
            tabs = treeUiState.tabs,
            streamState = streamViewport.streamState,
            targetHostIp = streamViewport.config.hostIp,
            hosts = dashboardUiState.hosts,
        )
    } else {
        treeUiState.tabs
    }
    LaunchedEffect(effectiveTabs, treeUiState.tabs) {
        if (effectiveTabs != treeUiState.tabs) {
            effectiveTabs.active?.let { treeViewModel.openTab(it) }
        } else {
            // From here on the user's own tab choice stands, stream or not.
            treeViewModel.setStreamFocusPending(false)
        }
    }

    StreamSpaceSync(inFullSpace, treeViewModel)
    val onToggleStreamPopOut: (ContentTab) -> Unit = { tab ->
        when (val surface = treeViewModel.uiState.value.streamSurface) {
            is StreamSurface.DetachedWindow -> DetachedStreamWindow.requestClose(surface.windowId)
            is StreamSurface.FullSpacePanel -> treeViewModel.dockStream()
            StreamSurface.InTab -> if (inFullSpace) {
                treeViewModel.popOutStream(tab.id, tab.streamSubject())
            } else {
                val windowId = DetachedStreamWindow.newWindowId()
                DetachedStreamWindow.expect(windowId)
                treeViewModel.detachStream(windowId, tab.id, tab.streamSubject())
                onDetachWindow(DetachedPanelActivity.PANEL_STREAM)
            }
        }
    }
    val wiring = rememberTreeWiring(
        dashboardViewModel = dashboardViewModel,
        dashboardUiState = dashboardUiState,
        terminalViewModel = terminalViewModel,
        streamViewModel = streamViewModel,
        treeViewModel = treeViewModel,
        treeUiState = treeUiState,
        effectiveTabs = effectiveTabs,
        onToggleStreamPopOut = onToggleStreamPopOut,
        monitoringViewModel = monitoringViewModel,
        monitoringUiState = monitoringUiState,
        onEnsureTabsVisible = if (inFullSpace) {
            { treeViewModel.setTabsVisible(true) }
        } else {
            null
        },
        settingsProblemInBanner = treeProblemBannerOnScreen(
            inFullSpace,
            treeUiState.treeVisible,
            treeUiState.tabsVisible,
        ),
        desktopViewModel = desktopViewModel,
    )
    val controller = wiring.controller

    // A desktop opened in Panels is reattached here once as its own tab; never launched again.
    LaunchedEffect(desktopViewModel, dashboardUiState.hosts) {
        val activeId = desktopViewModel?.uiState?.value?.activeHostId ?: return@LaunchedEffect
        val host = dashboardUiState.hosts.firstOrNull { it.id == activeId } ?: return@LaunchedEffect
        if (desktopViewModel.uiState.value.session(host.id) == null) return@LaunchedEffect
        val tab = desktopTabToSync(treeUiState.tabs, host, activeId) ?: return@LaunchedEffect
        controller.select(tab)
    }

    // Honour the helix_panel_id intent extra once: "terminal" selects the first terminal tab,
    // "stream" opens the stream tab (HELIX_STREAM_HOST_NAME preferred); "workspace" is the tree itself.
    var panelHandled by remember { mutableStateOf(initialPanelId == null) }
    LaunchedEffect(initialPanelId, dashboardUiState.hosts, terminalTabs.size) {
        if (panelHandled) return@LaunchedEffect
        when (initialPanelId) {
            DetachedPanelActivity.PANEL_TERMINAL -> terminalTabs.firstOrNull()?.let {
                controller.select(terminalContentTab(it))
                panelHandled = true
            }
            DetachedPanelActivity.PANEL_STREAM -> {
                val hosts = dashboardUiState.hosts
                val host = hosts.firstOrNull { isStreamHost(it) } ?: hosts.firstOrNull()
                if (host != null) {
                    controller.perform(TreeNode.Host(host, host.status), NodeAction.STREAM)
                    panelHandled = true
                }
            }
            else -> panelHandled = true
        }
    }

    val preferredStreamHost = dashboardUiState.hosts.firstOrNull { isStreamHost(it) }
        ?: dashboardUiState.hosts.firstOrNull()
    val pickerHost = streamViewport.selectedHost ?: preferredStreamHost
    val pickerStatus = pickerHost?.let { host ->
        resolveHostStatus(
            host = host,
            health = dashboardUiState.healthSummary,
            hostUpByKey = monitoringUiState.snapshot.hostUpByKey,
        )
    }
    val pickerMetrics = pickerHost?.let { dashboardUiState.liveMetrics[it.id] }
    val pickerState = pickerHost?.let {
        hostSummary(pickerStatus ?: HostStatus.UNKNOWN, pickerMetrics?.cpuPercent, pickerMetrics?.diskPercent)
    }
    val topBar: @Composable (Modifier, () -> Unit) -> Unit = { barModifier, afterOpen ->
        TreeTopBar(
            hostName = pickerHost?.displayName,
            hostState = pickerState,
            hostOptions = wiring.launchHosts.hosts,
            hostSummary = { entry ->
                val metrics = dashboardUiState.liveMetrics[entry.host.id]
                hostSummary(entry.status, metrics?.cpuPercent, metrics?.diskPercent)
            },
            hostsLoading = wiring.launchHosts.loading,
            hostsFailed = wiring.launchHosts.failed,
            selectedHost = pickerHost,
            onPickHost = streamViewModel::selectHost,
            onRefreshHosts = { dashboardViewModel.refreshHomelabData() },
            alertCount = monitoringUiState.activeAlertCount,
            onAlerts = {
                if (controller.openGlobal(TabKind.ALERTS)) {
                    if (inFullSpace) treeViewModel.setTabsVisible(true)
                    afterOpen()
                }
            },
            inFullSpace = inFullSpace,
            isXr = inFullSpace || spatialUiState.isAndroidXr || spatialUiState.isUrxrGlasses,
            treeVisible = treeUiState.treeVisible,
            tabsVisible = treeUiState.tabsVisible,
            canDetach = !inFullSpace,
            canUseTrackpad = spatialUiState.isUrxrGlasses,
            onRefresh = { dashboardViewModel.refreshHomelabData() },
            onSnippets = {
                if (controller.openGlobal(TabKind.SNIPPETS)) {
                    if (inFullSpace) treeViewModel.setTabsVisible(true)
                    afterOpen()
                }
            },
            onSwitchSpace = { if (inFullSpace) onRequestHomeSpace() else onRequestFullSpace() },
            onRecenter = { spatialViewModel.recenter3Dof() },
            onTrackpad = {
                onOpenTrackpad?.invoke() ?: spatialViewModel.setTrackpadDismissed(null)
            },
            onToggleTree = treeViewModel::toggleTreeVisible,
            onToggleTabs = treeViewModel::toggleTabsVisible,
            onDetach = { panelId ->
                if (panelId == DetachedPanelActivity.PANEL_STREAM && !inFullSpace) {
                    if (treeViewModel.uiState.value.streamSurface == StreamSurface.InTab) {
                        val ownerTab = effectiveTabs.active?.takeIf { it.kind == TabKind.STREAM }
                            ?: effectiveTabs.tabs.firstOrNull { it.kind == TabKind.STREAM }
                        val windowId = DetachedStreamWindow.newWindowId()
                        DetachedStreamWindow.expect(windowId)
                        treeViewModel.detachStream(windowId, ownerTab?.id, ownerTab?.streamSubject())
                        onDetachWindow(panelId)
                    }
                } else {
                    onDetachWindow(panelId)
                }
            },
            onSettings = {
                wiring.openSettings(null)
                afterOpen()
            },
            onSignOut = wiring.signOut,
            modifier = barModifier,
        )
    }
    val banners: @Composable () -> Unit = {
        TreeBanners(dashboardViewModel, dashboardUiState, treeViewModel, treeUiState)
    }

    when {
        inFullSpace -> FullSpaceLayout(
            streamViewport = streamViewport,
            treeViewModel = treeViewModel,
            treeState = treeUiState,
            effectiveTabs = effectiveTabs,
            env = wiring.env,
            topBar = { barModifier -> topBar(barModifier) {} },
            banners = banners,
            treePane = wiring.treePane,
            tabsPane = wiring.tabsPane,
        )
        // A Home Space panel resized to phone width cannot fit the fixed tree column plus tabs: use the
        // phone layout there (single pane with back navigation); widen the panel to get detach/Full Space back.
        spatialUiState.isAndroidXr && isNarrowWindow() -> AdaptiveTreeLayout(
            modifier = modifier,
            tabs = effectiveTabs,
            onSelectTab = controller::select,
            header = { afterOpen -> topBar(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), afterOpen) },
            banners = banners,
            treePane = wiring.treePane,
            tabsPane = wiring.tabsPane,
            asks = wiring.asks,
            alertCount = monitoringUiState.activeAlertCount,
            hasCriticalAlerts = monitoringUiState.hasCriticalAlerts,
            treeVisible = treeUiState.treeVisible,
        )
        spatialUiState.isAndroidXr -> Column(modifier.fillMaxSize()) {
            topBar(Modifier.padding(start = 8.dp, end = 8.dp, top = 8.dp)) {}
            banners()
            HomeSpaceLayout(treeUiState.treeVisible, wiring.treePane, wiring.tabsPane)
        }
        else -> AdaptiveTreeLayout(
            modifier = modifier,
            tabs = effectiveTabs,
            onSelectTab = controller::select,
            header = { afterOpen -> topBar(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), afterOpen) },
            banners = banners,
            treePane = wiring.treePane,
            tabsPane = wiring.tabsPane,
            asks = wiring.asks,
            alertCount = monitoringUiState.activeAlertCount,
            hasCriticalAlerts = monitoringUiState.hasCriticalAlerts,
            treeVisible = treeUiState.treeVisible,
        )
    }
}

/**
 * Content of a detached "workspace" window in concept A: the tree plus its tab content, opening nodes in
 * that window. Uses its own ViewModels (the window is a separate Activity) over the shared repositories.
 */
@Composable
fun DetachedTreeWorkspace(
    dashboardViewModel: DashboardViewModel,
    terminalViewModel: TerminalViewModel,
    streamViewModel: StreamViewModel,
    treeViewModel: TreeViewModel,
    monitoringViewModel: MonitoringViewModel?,
    modifier: Modifier = Modifier,
) {
    val dashboardUiState by dashboardViewModel.uiState.collectAsStateWithLifecycle()
    val treeUiState by treeViewModel.uiState.collectAsStateWithLifecycle()
    val monitoringUiState = monitoringViewModel?.uiState?.collectAsStateWithLifecycle()?.value
        ?: MonitoringUiState()
    val wiring = rememberTreeWiring(
        dashboardViewModel = dashboardViewModel,
        dashboardUiState = dashboardUiState,
        terminalViewModel = terminalViewModel,
        streamViewModel = streamViewModel,
        treeViewModel = treeViewModel,
        treeUiState = treeUiState,
        monitoringViewModel = monitoringViewModel,
        monitoringUiState = monitoringUiState,
    )
    AdaptiveTreeLayout(
        modifier = modifier,
        tabs = treeUiState.tabs,
        onSelectTab = wiring.controller::select,
        header = {},
        banners = { TreeBanners(dashboardViewModel, dashboardUiState, treeViewModel, treeUiState) },
        treePane = wiring.treePane,
        tabsPane = wiring.tabsPane,
        asks = wiring.asks,
        alertCount = monitoringUiState.activeAlertCount,
        hasCriticalAlerts = monitoringUiState.hasCriticalAlerts,
    )
}

@Composable
private fun TreeBanners(
    dashboardViewModel: DashboardViewModel,
    dashboardUiState: DashboardUiState,
    treeViewModel: TreeViewModel,
    treeUiState: TreeUiState,
) {
    // Its tab can be the chosen one while the tree covers it, or its panel is hidden.
    val onSnippets = dashboardViewModel.snippets.inView
    val snippetFailure = (dashboardUiState.snippetRun as? SnippetRun.Failed)?.reason
    StatusBanners(
        wol = dashboardUiState.wolStatus,
        snippet = dashboardUiState.lastSnippetOutput,
        // The Snippets page shows its own output and failure.
        showSnippet = !onSnippets,
        snippetTitle = { snippetResultTitle(it, dashboardUiState.snippets, dashboardUiState.hosts) },
        error = dashboardUiState.errorMessage ?: snippetFailure.takeUnless { onSnippets },
        onClearError = {
            if (dashboardUiState.errorMessage != null) {
                dashboardViewModel.clearError()
            } else {
                dashboardViewModel.clearSnippetOutput()
            }
        },
        message = treeUiState.message,
        onClearMessage = { treeViewModel.clearMessage() },
    )
}

/**
 * 1. Phone/tablet/window: tree in the list pane, tabbed content in the detail pane (single pane on compact).
 * [header] receives a callback that switches to the detail pane, so top-bar tabs (Alerts, Settings,
 * Snippets) are visible on compact screens. On compact screens the open tabs also show as a switcher under the tree.
 */
@Suppress("FunctionNaming", "LongMethod") // Compose UI conventions; one list-detail scaffold.
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
internal fun AdaptiveTreeLayout(
    tabs: TabsState,
    onSelectTab: (ContentTab) -> Unit,
    header: @Composable (afterOpen: () -> Unit) -> Unit,
    banners: @Composable () -> Unit,
    treePane: @Composable (Modifier, () -> Unit) -> Unit,
    tabsPane: @Composable (Modifier, (() -> Unit)?) -> Unit,
    /** A question is waiting on the tab in front, so the tree must not cover it. */
    asks: Boolean,
    modifier: Modifier = Modifier,
    alertCount: Int = 0,
    hasCriticalAlerts: Boolean = false,
    /** False hides the tree list and gives the tab content the whole window. */
    treeVisible: Boolean = true,
) {
    val navigator = rememberListDetailPaneScaffoldNavigator<Nothing>()
    val scope = rememberCoroutineScope()
    val singlePane = navigator.scaffoldDirective.maxHorizontalPartitions == 1
    val showDetail: () -> Unit = { scope.launch { navigator.navigateTo(ListDetailPaneScaffoldRole.Detail) } }
    val hasTabs = tabs.tabs.isNotEmpty()

    BackHandler(enabled = treeVisible && navigator.canNavigateBack()) {
        scope.launch { navigator.navigateBack() }
    }
    LaunchedEffect(asks) { if (asks) navigator.navigateTo(ListDetailPaneScaffoldRole.Detail) }
    // Closing the last tab on a compact screen returns to the tree.
    LaunchedEffect(hasTabs) {
        if (!hasTabs && navigator.canNavigateBack()) navigator.navigateBack()
    }

    Column(modifier.fillMaxSize()) {
        header(showDetail)
        banners()
        if (!treeVisible) {
            tabsPane(Modifier.weight(1f).fillMaxSize(), null)
        } else {
            ListDetailPaneScaffold(
                modifier = Modifier.weight(1f),
                directive = navigator.scaffoldDirective,
                value = navigator.scaffoldValue,
                listPane = {
                    AnimatedPane {
                        Column(
                            Modifier.fillMaxSize()
                                .background(HelixPanel)
                                .windowInsetsPadding(WindowInsets.navigationBars),
                        ) {
                            treePane(
                                Modifier.weight(1f).fillMaxWidth().onEveryPress {
                                    if (navigator.currentDestination?.pane != ListDetailPaneScaffoldRole.List) {
                                        scope.launch { navigator.navigateTo(ListDetailPaneScaffoldRole.List) }
                                    }
                                },
                                showDetail,
                            )
                            if (singlePane) {
                                OpenTabsStrip(
                                    tabs = tabs,
                                    onSelect = onSelectTab,
                                    onOpen = showDetail,
                                    alertCount = alertCount,
                                    hasCriticalAlerts = hasCriticalAlerts,
                                )
                            }
                        }
                    }
                },
                detailPane = {
                    AnimatedPane {
                        tabsPane(
                            Modifier.fillMaxSize().onEveryPress {
                                if (navigator.currentDestination?.pane != ListDetailPaneScaffoldRole.Detail) {
                                    showDetail()
                                }
                            },
                            if (singlePane) {
                                { scope.launch { navigator.navigateBack() } }
                            } else {
                                null
                            },
                        )
                    }
                },
            )
        }
    }
}

/**
 * 2. Android XR Home Space: one panel, tree on the left, tab content on the right; hiding the tree gives
 * all width to the tabs.
 */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun HomeSpaceLayout(
    treeVisible: Boolean,
    treePane: @Composable (Modifier, () -> Unit) -> Unit,
    tabsPane: @Composable (Modifier, (() -> Unit)?) -> Unit,
) {
    if (!treeVisible) {
        tabsPane(Modifier.fillMaxSize().padding(start = 8.dp, end = 8.dp, bottom = 8.dp), null)
        return
    }
    Row(
        modifier = Modifier.fillMaxSize().padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(HOME_SPACE_GAP_DP.dp),
    ) {
        treePane(
            Modifier.width(TREE_WIDTH_DP.dp).fillMaxHeight().background(HelixPanel)
                .windowInsetsPadding(WindowInsets.navigationBars),
        ) {}
        tabsPane(Modifier.weight(1f).fillMaxHeight(), null)
    }
}

/**
 * 3. Android XR Full Space: tree in a left SpatialPanel, tabbed content in a large center SpatialPanel,
 * an optional floating media SpatialPanel and a pop-out stream panel sized from the stream resolution.
 * Panel visibility reuses [SpatialPanelId]: LEFT_TERMINAL = tree, CENTER_DESKTOP = tabs, FLOATING_MEDIA = media.
 * Every panel has its own HelixMenuHost, so menus draw inside that panel on the glasses.
 */
@Suppress("FunctionNaming", "LongMethod") // Compose UI conventions; the spatial panels share one layout.
@Composable
private fun FullSpaceLayout(
    streamViewport: StreamViewportState,
    treeViewModel: TreeViewModel,
    treeState: TreeUiState,
    effectiveTabs: TabsState,
    env: TabEnv,
    topBar: @Composable (Modifier) -> Unit,
    banners: @Composable () -> Unit,
    treePane: @Composable (Modifier, () -> Unit) -> Unit,
    tabsPane: @Composable (Modifier, (() -> Unit)?) -> Unit,
) {
    val resolution = streamViewport.streamState.settingsInUse(streamViewport.config).resolution
    val streamWidthDp = resolution.spatialPanelWidthDp(
        videoHeightDp = FULL_SPACE_CENTER_HEIGHT_DP,
        chromeHorizontalDp = 0,
        minWidthDp = STREAM_MIN_WIDTH_DP,
        maxWidthDp = STREAM_MAX_WIDTH_DP,
    )
    val isActivelyStreaming = isStreamUnderWay(streamViewport.streamState)

    val treeVisible = treeState.treeVisible
    val tabsVisible = treeState.tabsVisible
    val isCenterStream = effectiveTabs.active?.kind == TabKind.STREAM &&
        treeState.streamSurface == StreamSurface.InTab
    val centerWidthDp = if (isCenterStream) streamWidthDp else FULL_SPACE_DEFAULT_CENTER_WIDTH_DP
    val treeOffsetX = -resolution.spatialWingOffsetXDp(
        centerWidthDp = centerWidthDp,
        wingWidthDp = FULL_SPACE_TREE_WIDTH_DP,
        gapDp = 20,
    )

    Subspace(modifier = SubspaceModifier) {
        if (treeVisible) SpatialPanel(
            modifier = SubspaceModifier
                .width(FULL_SPACE_TREE_WIDTH_DP.dp)
                .height(FULL_SPACE_CENTER_HEIGHT_DP.dp)
                .offset(treeOffsetX.dp, 0.dp, PANEL_DEPTH_Z_DP.dp)
                .rotate(0f, TREE_YAW_DEGREES, 0f)
                .movable()
                .resizable(),
        ) {
            HelixMenuHost(Modifier.fillMaxSize()) {
                Surface(
                    Modifier.fillMaxSize(),
                    color = FULL_SPACE_SURFACE_COLOR,
                    shape = RoundedCornerShape(CornerMedium),
                ) {
                    Column(Modifier.fillMaxSize()) {
                        topBar(Modifier.padding(FULL_SPACE_PANEL_PADDING_DP.dp))
                        banners()
                        treePane(Modifier.weight(1f).fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars)) {}
                    }
                }
            }
        }

        if (tabsVisible) SpatialPanel(
            modifier = SubspaceModifier
                .width(centerWidthDp.dp)
                .height(FULL_SPACE_CENTER_HEIGHT_DP.dp)
                .offset(0.dp, 0.dp, 0.dp)
                .movable()
                .resizable(),
        ) {
            HelixMenuHost(Modifier.fillMaxSize()) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = FULL_SPACE_SURFACE_COLOR,
                    shape = RoundedCornerShape(if (isCenterStream && isActivelyStreaming) 0.dp else CornerMedium),
                ) {
                    Column(Modifier.fillMaxSize()) {
                        if (!treeVisible) {
                            topBar(Modifier.padding(FULL_SPACE_PANEL_PADDING_DP.dp))
                            banners()
                        }
                        tabsPane(Modifier.weight(1f).fillMaxSize(), null)
                    }
                }
            }
        }

        if (!treeVisible && !tabsVisible) SpatialPanel(
            modifier = SubspaceModifier
                .width(FULL_SPACE_SMALL_PANEL_WIDTH_DP.dp)
                .height(FULL_SPACE_SMALL_PANEL_HEIGHT_DP.dp)
                .movable(),
        ) {
            HelixMenuHost(Modifier.fillMaxSize()) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = FULL_SPACE_SURFACE_COLOR,
                    shape = RoundedCornerShape(CornerLarge),
                ) {
                    Box(Modifier.fillMaxSize().padding(FULL_SPACE_PANEL_PADDING_DP.dp)) {
                        topBar(Modifier.fillMaxWidth())
                    }
                }
            }
        }

        if (treeState.streamPoppedOut) SpatialPanel(
            modifier = SubspaceModifier
                .width(streamWidthDp.dp)
                .height(FULL_SPACE_POPPED_STREAM_HEIGHT_DP.dp)
                .offset(0.dp, FULL_SPACE_POPPED_STREAM_Y_DP.dp, POPPED_DEPTH_Z_DP.dp)
                .movable()
                .resizable(),
        ) {
            HelixMenuHost(Modifier.fillMaxSize()) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = FULL_SPACE_SURFACE_COLOR,
                    shape = RoundedCornerShape(if (isActivelyStreaming) 0.dp else CornerMedium),
                ) {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(FULL_SPACE_PANEL_PADDING_DP.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                streamStateLine(streamViewport.streamState).orEmpty(),
                                style = MaterialTheme.typography.bodyMedium,
                                color = HelixTextSecondary,
                                modifier = Modifier.weight(1f).padding(start = 8.dp),
                            )
                            HelixButton(
                                label = "Dock it back",
                                onClick = treeViewModel::dockStream,
                                variant = HelixButtonVariant.Secondary,
                            )
                        }
                        Box(Modifier.weight(1f).fillMaxWidth()) { TreeStream(env) }
                    }
                }
            }
        }
    }
}

/**
 * Wake-on-LAN, snippet, error and tree-message banners. WOL and snippet results are tracked by identity
 * ([BannerTracker]) and dismissed by event id, so an identical repeated result shows (and can be dismissed) again.
 */
@Composable
private fun StatusBanners(
    wol: WolWakeResult?,
    snippet: SnippetExecutionResult?,
    showSnippet: Boolean,
    snippetTitle: (SnippetExecutionResult) -> String,
    error: String?,
    onClearError: () -> Unit,
    message: String?,
    onClearMessage: () -> Unit,
) {
    val wolTracker = remember { BannerTracker<WolWakeResult>() }
    val snippetTracker = remember { BannerTracker<SnippetExecutionResult>() }
    val wolEvent = wolTracker.observe(wol)
    val snippetEvent = snippetTracker.observe(snippet)
    var dismissedWol by remember { mutableStateOf(0L) }
    var dismissedSnippet by remember { mutableStateOf(0L) }

    AnimatedVisibility(visible = wolEvent != null && wolEvent.id != dismissedWol) {
        wolEvent?.let { event ->
            val it = event.value
            val message = it.message ?: if (it.success) {
                "Magic packet sent to ${it.deviceName ?: it.macAddress}"
            } else {
                "Failed to send magic packet"
            }
            Banner(
                text = "WOL: $message",
                color = if (it.success) HelixHealthy else HelixError,
                icon = true,
            ) { dismissedWol = event.id }
        }
    }
    AnimatedVisibility(visible = showSnippet && snippetEvent != null && snippetEvent.id != dismissedSnippet) {
        snippetEvent?.let { event ->
            SnippetBanner(event.value, snippetTitle(event.value)) { dismissedSnippet = event.id }
        }
    }
    AnimatedVisibility(visible = error != null) { error?.let { Banner(it, HelixError, onDismiss = onClearError) } }
    AnimatedVisibility(visible = message != null) {
        message?.let { Banner(it, HelixWarning, onDismiss = onClearMessage) }
    }
}

/** Full snippet output in a scrollable, monospace box. */
@Composable
private fun SnippetBanner(result: SnippetExecutionResult, title: String, onDismiss: () -> Unit) {
    val color = if (result.success) HelixHealthy else HelixError
    Column(
        Modifier
            .fillMaxWidth()
            .background(color.copy(alpha = 0.15f))
            .padding(start = 12.dp, top = 4.dp, bottom = 8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(title, color = color, style = MaterialTheme.typography.labelLarge)
            IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) { Text("✕", color = color) }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 180.dp)
                .padding(end = 12.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                result.combinedOutput.ifBlank { "(no output)" },
                color = color,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            )
        }
    }
}

@Composable
private fun Banner(text: String, color: Color, icon: Boolean = false, onDismiss: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(color.copy(alpha = 0.15f))
            .padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (icon) Icon(HelixIcons.Power, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
        Text(
            text,
            color = color,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f).padding(vertical = 6.dp),
            maxLines = 3,
        )
        IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) { Text("✕", color = color) }
    }
}

/**
 * Switching Home Space <-> Full Space docks the stream back into its tab instead of leaving two surfaces:
 * a detached Home window is asked to close through its settings guard, and a Full Space panel is docked.
 */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
internal fun StreamSpaceSync(inFullSpace: Boolean, treeViewModel: TreeViewModel) {
    LaunchedEffect(inFullSpace) {
        val surface = treeViewModel.uiState.value.streamSurface
        when {
            inFullSpace && surface is StreamSurface.DetachedWindow ->
                DetachedStreamWindow.requestClose(surface.windowId)
            !inFullSpace && surface is StreamSurface.FullSpacePanel -> treeViewModel.dockStream()
        }
    }
}

/** Window narrower than the Material compact breakpoint (a phone, or a Home Space panel resized that small). */
@Composable
private fun isNarrowWindow(): Boolean = LocalConfiguration.current.screenWidthDp < COMPACT_WIDTH_DP

private const val COMPACT_WIDTH_DP = 600
