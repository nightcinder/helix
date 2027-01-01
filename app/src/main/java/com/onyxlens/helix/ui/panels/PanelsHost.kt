package com.onyxlens.helix.ui.panels

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.rememberNavigationSuiteScaffoldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.xr.compose.platform.LocalSpatialCapabilities
import com.onyxlens.helix.ui.cockpit.CockpitDock
import com.onyxlens.helix.ui.cockpit.DockRank
import com.onyxlens.helix.ui.cockpit.DockRow
import com.onyxlens.helix.ui.dashboard.DisplayBackendPill
import com.onyxlens.helix.ui.cockpit.DockWhole
import com.onyxlens.helix.ui.cockpit.dockRank
import com.onyxlens.helix.ui.cockpit.EmbeddedMediaState
import com.onyxlens.helix.ui.cockpit.LiveStreamStatusChip
import com.onyxlens.helix.ui.cockpit.LocalEmbeddedMediaHost
import com.onyxlens.helix.ui.cockpit.MediaPlacement
import com.onyxlens.helix.ui.house.HousePanel
import com.onyxlens.helix.ui.house.LocalHouseEnabled
import com.onyxlens.helix.ui.parts.PageOver
import com.onyxlens.helix.ui.parts.onEveryPress
import com.onyxlens.helix.ui.settings.CanOpenSettings
import com.onyxlens.helix.ui.settings.SettingsPanel
import com.onyxlens.helix.ui.settings.SettingsSection
import com.onyxlens.helix.ui.settings.SettingsState
import com.onyxlens.helix.ui.settings.rememberSettingsState
import com.onyxlens.helix.ui.spatial.AndroidXrCockpitScreen
import com.onyxlens.helix.ui.spatial.LocalUrxrCursorController
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.DesktopViewModel
import com.onyxlens.helix.ui.state.MonitoringViewModel
import com.onyxlens.helix.ui.state.SpatialViewModel
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.stream.StreamControls
import com.onyxlens.helix.ui.stream.isStreamUnderWay
import com.onyxlens.helix.ui.stream.streamControlsVisibility
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import com.onyxlens.helix.ui.theme.HelixHeader
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixMotion
import com.onyxlens.helix.ui.theme.rememberReducedMotion
import com.onyxlens.helix.ui.workspace.WorkspaceLinks

/** Width at which phone/tablet layouts switch to the terminal + right-wing two-pane split. */
private val WIDE_BREAKPOINT = 840.dp

/** [start] is where a saved place that this build cannot open ends up. */
internal fun panelNavStateSaver(houseEnabled: Boolean, start: CockpitArea) = listSaver<PanelNavState, Int>(
    save = { it.toSaveable() },
    restore = { PanelNavState.fromSaveable(it, houseEnabled) ?: PanelNavState(area = start) },
)

/**
 * Concept B root: routes between Full Space (spatial panels), Home Space (single tabbed panel) and
 * phone/tablet (navigation suite). The sign-in gate lives in DashboardScreen above this.
 */
@Composable
fun HelixPanelsHost(
    dashboardViewModel: DashboardViewModel,
    terminalViewModel: TerminalViewModel,
    workspaceViewModel: WorkspaceViewModel,
    streamViewModel: StreamViewModel,
    spatialViewModel: SpatialViewModel,
    initialArea: CockpitArea,
    onDetachWindow: (String) -> Unit,
    onRequestFullSpace: () -> Unit,
    onRequestHomeSpace: () -> Unit,
    modifier: Modifier = Modifier,
    monitoringViewModel: MonitoringViewModel? = null,
    /** Non-null only while URXR glasses are connected: opens the trackpad deck from the menu. */
    onOpenTrackpad: (() -> Unit)? = null,
    desktopViewModel: DesktopViewModel? = null,
) {
    val inFullSpace = LocalSpatialCapabilities.current.isSpatialUiEnabled
    // Single nav state for every layout so tabs survive Home Space <-> Full Space switches.
    val houseEnabled = LocalHouseEnabled.current
    val areas = cockpitAreas(houseEnabled)
    val navSaver = remember(houseEnabled, initialArea) { panelNavStateSaver(houseEnabled, initialArea) }
    var nav by rememberSaveable(initialArea, stateSaver = navSaver) {
        mutableStateOf(PanelNavState(area = initialArea))
    }
    val settings = rememberSettingsState()
    val mediaHost = LocalEmbeddedMediaHost.current
    val mediaAvailable = mediaHost.isAvailable()
    if (inFullSpace) {
        AndroidXrCockpitScreen(
            nav = nav,
            onNavChange = { nav = it },
            settings = settings,
            spatialViewModel = spatialViewModel,
            dashboardViewModel = dashboardViewModel,
            streamViewModel = streamViewModel,
            terminalViewModel = terminalViewModel,
            workspaceViewModel = workspaceViewModel,
            monitoringViewModel = monitoringViewModel,
            onDetachWindow = onDetachWindow,
            onRequestFullSpace = onRequestFullSpace,
            onRequestHomeSpace = onRequestHomeSpace,
            desktopViewModel = desktopViewModel,
        )
        return
    }

    val isAndroidXr by spatialViewModel.uiState.collectSliceWithLifecycle { it.isAndroidXr }
    val termixBaseUrl by dashboardViewModel.uiState.collectSliceWithLifecycle {
        it.authState.config.termixBaseUrl
    }
    val location = rememberNetworkLocation(
        probeHost = NetworkLocationClassifier.hostOf(termixBaseUrl)
            .ifBlank { NetworkLocationClassifier.DEFAULT_HOST },
    )

    val network = location.takeIf { it != NetworkLocation.CHECKING }?.label
    val screenWidthDp = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
    val screenHeightDp = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp
    val phone = !isAndroidXr
    val streaming by streamViewModel.uiState.collectSliceWithLifecycle {
        streamControlsVisibility(it.streamState).any
    }
    val streamUnderWay by streamViewModel.uiState.collectSliceWithLifecycle { isStreamUnderWay(it.streamState) }
    val cover = when {
        settings.isOpen -> CoverPage.SETTINGS
        nav.media && mediaAvailable -> CoverPage.MEDIA
        else -> null
    }
    // Phone or tablet in landscape with a stream running: system bars and bottom navigation step aside.
    val immersive = landscapeImmersive(phone, screenWidthDp, screenHeightDp, streaming && cover == null, nav.area)
    var immersiveChromeShown by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(immersive) { if (immersive) immersiveChromeShown = false }
    val hideChrome = immersive && !immersiveChromeShown
    // Detach rows exist only in Home Space; the Trackpad rows only while URXR glasses are connected.
    val cursorController = LocalUrxrCursorController.current
    val overflowEntries = overflowMenuEntries(
        canDetach = !phone,
        hasTrackpad = onOpenTrackpad != null,
    )
    val onOverflow: (OverflowEntry) -> Unit = { entry ->
        when (entry.action) {
            OverflowAction.DETACH -> entry.panelId?.let { onDetachWindow(it) }
            OverflowAction.SETTINGS -> settings.open()
            OverflowAction.REFRESH -> {
                dashboardViewModel.refreshHomelabData()
                workspaceViewModel.refresh()
            }
            OverflowAction.TRACKPAD -> onOpenTrackpad?.invoke()
            OverflowAction.TRACKPAD_GUIDE -> cursorController?.setCheatSheetVisible(true)
            OverflowAction.SIGN_OUT -> settings.askToSignOut(dashboardViewModel::signOut)
        }
    }

    // The one 56dp header: the same dock as Full Space / URXR, spanning the width. Home Space puts the area tabs on
    // the left; the phone puts the status chip there and uses the bottom bar for areas. While streaming it also
    // holds the HUD (Keys, Clipboard, Disconnect), so nothing is drawn over the video.
    @Composable
    fun header(areaTabs: Boolean) {
        // A tight phone header moves the HUD to its own row so the status chip keeps its width.
        val controlsOwnRow = streamControlsPlacement(screenWidthDp, streaming, phone) == StreamControlsPlacement.OWN_ROW
        val alertSummary = monitoringViewModel?.uiState?.collectSliceWithLifecycle {
            it.activeAlertCount to it.hasCriticalAlerts
        }?.value ?: (0 to false)
        val tabsSlot: @Composable () -> Unit = {
            HomeTabs(areas, nav.area.takeIf { cover == null }, dashboardViewModel) { area ->
                settings.leave { nav = nav.selectArea(area) }
            }
        }
        val controlsSlot: @Composable () -> Unit = {
            DockRow {
                StreamControls(streamViewModel, compact = false)
                if (immersive) {
                    ImmersiveCollapseButton(onHideChrome = { immersiveChromeShown = false }, compact = true)
                }
            }
        }
        // The app draws edge to edge, so the header must clear the status bar itself or the dock chip is
        // painted over the clock. On an external presentation display there is no status bar and this is zero.
        Column(modifier = Modifier.statusBarsPadding()) {
            CockpitDock(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                fillWidth = true,
                chipAtStart = !areaTabs,
                leading = if (areaTabs) tabsSlot else null,
                // Phone has Media in the bottom bar.
                mediaSelected = cover == CoverPage.MEDIA,
                onToggleMedia = if (areaTabs && mediaAvailable) {
                    { settings.leave { nav = nav.copy(media = cover != CoverPage.MEDIA) } }
                } else null,
                alertCount = alertSummary.first,
                hasCriticalAlerts = alertSummary.second,
                alertsSelected = cover == null && nav.alertsInFront,
                onOpenAlerts = {
                    settings.leave {
                        nav = nav.showAlerts()
                        workspaceViewModel.pages.leave()
                    }
                },
                streamChipContent = { LiveStreamStatusChip(streamViewModel.uiState, network) },
                onToggleSpace = if (isAndroidXr) onRequestFullSpace else null,
                onRecenter = if (isAndroidXr) spatialViewModel::recenter3Dof else null,
                inFullSpace = false,
                streamControls = if (streaming && !controlsOwnRow) controlsSlot else null,
                overflow = { OverflowMenuButton(overflowEntries, onOverflow) },
            )
            if (streaming && controlsOwnRow) {
                PhoneStreamControlsRow(streamViewModel, compact = phoneControlsCompact(screenWidthDp))
            }
            HeaderStatusBarsLeaf(dashboardViewModel = dashboardViewModel, monitoringViewModel = monitoringViewModel)
        }
    }

    val center: @Composable (Modifier) -> Unit = { m ->
        CanOpenSettings(settings::open) {
            CenterPanel(
                streamViewModel = streamViewModel,
                dashboardViewModel = dashboardViewModel,
                monitoringViewModel = monitoringViewModel,
                modifier = m,
                phone = phone,
                desktopViewModel = desktopViewModel,
            )
        }
    }
    val terminal: @Composable (Modifier) -> Unit = { m ->
        TerminalPanel(
            terminalViewModel = terminalViewModel,
            dashboardViewModel = dashboardViewModel,
            monitoringViewModel = monitoringViewModel,
            nav = nav,
            onNavChange = { nav = it },
            modifier = m,
        )
    }
    val rightWing: @Composable (Modifier) -> Unit = { m ->
        RightWingPanel(
            nav = nav,
            onNavChange = { nav = it },
            dashboardViewModel = dashboardViewModel,
            workspaceViewModel = workspaceViewModel,
            monitoringViewModel = monitoringViewModel,
            links = WorkspaceLinks(
                openConsole = { hostId, hostName, containerId, containerName ->
                    terminalViewModel.openDockerConsoleTab(hostId, hostName, containerId, containerName)
                    nav = nav.showTerminal()
                },
                openTerminal = { host ->
                    if (host.enableTerminal) {
                        terminalViewModel.openHostSshTab(host)
                        nav = nav.showTerminal()
                    }
                },
                stream = if (streamUnderWay) {
                    null
                } else {
                    { host ->
                        desktopViewModel?.deactivate()
                        streamViewModel.selectHost(host)
                        nav = nav.selectArea(CockpitArea.STREAM)
                    }
                },
                openDesktop = desktopViewModel?.let { vm ->
                    { host ->
                        nav = openDesktopInCentre(nav, host, vm).selectArea(CockpitArea.STREAM)
                    }
                },
            ),
            modifier = m,
        )
    }

    val pages: @Composable (Modifier, @Composable () -> Unit) -> Unit = { m, area ->
        CockpitPages(
            cover = cover,
            settings = settings,
            dashboardViewModel = dashboardViewModel,
            streamViewModel = streamViewModel,
            onLeaveMedia = { nav = nav.copy(media = false) },
            pictureUnder = streaming && nav.area == CockpitArea.STREAM,
            modifier = m,
            content = area,
        )
    }

    if (isAndroidXr) {
        // Android XR Home Space: ONE panel, the areas as top-level tabs.
        Column(modifier = modifier.fillMaxSize()) {
            header(areaTabs = true)
            pages(Modifier.weight(1f)) {
                when (nav.area) {
                    CockpitArea.STREAM -> center(Modifier.fillMaxSize())
                    CockpitArea.TERMINAL -> terminal(Modifier.fillMaxSize())
                    CockpitArea.WORKSPACE -> rightWing(Modifier.fillMaxSize())
                    CockpitArea.HOUSE -> HousePanel(Modifier.fillMaxSize(), everyRoom = true)
                }
            }
        }
        return
    }

    // Phone / tablet 2D.
    ImmersiveSystemBars(enabled = immersive)
    val navState = rememberNavigationSuiteScaffoldState()
    LaunchedEffect(hideChrome) { if (hideChrome) navState.hide() else navState.show() }
    val reducedMotion = rememberReducedMotion()
    NavigationSuiteScaffold(
        navigationSuiteItems = {
            areas.forEach { area ->
                item(
                    icon = { Icon(area.icon(), contentDescription = area.title) },
                    label = { androidx.compose.material3.Text(area.title) },
                    selected = cover == null && nav.area == area,
                    onClick = { settings.leave { nav = nav.selectArea(area) } },
                )
            }
            // Media lies over the area that was open, and Back returns to that one.
            if (mediaAvailable) {
                item(
                    icon = { Icon(HelixIcons.Media, contentDescription = "Media") },
                    label = { androidx.compose.material3.Text("Media") },
                    selected = cover == CoverPage.MEDIA,
                    onClick = { settings.leave { nav = nav.copy(media = true) } },
                )
            }
        },
        modifier = modifier.fillMaxSize(),
        state = navState,
        navigationSuiteColors = NavigationSuiteDefaults.colors(
            navigationBarContainerColor = HelixHeader,
            navigationRailContainerColor = HelixHeader,
        ),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            AnimatedVisibility(
                visible = !hideChrome,
                enter = if (reducedMotion) {
                    fadeIn(tween(HelixMotion.FAST_MS))
                } else {
                    expandVertically(tween(HelixMotion.STANDARD_MS, easing = HelixMotion.StandardEasing)) +
                        fadeIn(tween(HelixMotion.STANDARD_MS, easing = HelixMotion.StandardEasing))
                },
                exit = if (reducedMotion) {
                    fadeOut(tween(HelixMotion.FAST_MS))
                } else {
                    shrinkVertically(tween(HelixMotion.EMPHASIZED_MS, easing = HelixMotion.EmphasizedEasing)) +
                        fadeOut(tween(HelixMotion.EMPHASIZED_MS, easing = HelixMotion.EmphasizedEasing))
                },
            ) {
                header(areaTabs = false)
            }
            pages(Modifier.weight(1f).fillMaxWidth()) {
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val split = maxWidth >= WIDE_BREAKPOINT && nav.isSplitArea
                    // Each page has one place here for one and for two halves. In another place Compose would build it
                    // anew when the phone turns, without its focus, the keyboard and everything it remembers.
                    Row(modifier = Modifier.fillMaxSize()) {
                        val half = Modifier.weight(1f).fillMaxHeight()
                        if (nav.area == CockpitArea.STREAM) center(half)
                        if (split || nav.area == CockpitArea.TERMINAL) {
                            terminal(half.onEveryPress { nav = nav.selectArea(CockpitArea.TERMINAL) })
                        }
                        if (split || nav.area == CockpitArea.WORKSPACE) {
                            rightWing(half.onEveryPress { nav = nav.selectArea(CockpitArea.WORKSPACE) })
                        }
                        if (nav.area == CockpitArea.HOUSE) {
                            HousePanel(half)
                        }
                    }
                }
            }
        }
        if (hideChrome) {
            ImmersiveRevealButton(
                onShowChrome = { immersiveChromeShown = true },
                modifier = Modifier.align(Alignment.TopCenter),
            )
        }
        }
    }
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun HeaderStatusBarsLeaf(
    dashboardViewModel: DashboardViewModel,
    monitoringViewModel: MonitoringViewModel?,
) {
    val dashLoading by dashboardViewModel.uiState.collectSliceWithLifecycle { it.isLoading }
    val monLoading = monitoringViewModel?.uiState?.collectSliceWithLifecycle { it.isLoading }?.value == true
    val errorMessage by dashboardViewModel.uiState.collectSliceWithLifecycle { it.errorMessage }
    HeaderLoadingBar(dashLoading || monLoading)
    errorMessage?.let { ErrorBanner(message = it, onDismiss = dashboardViewModel::clearError) }
}

/** The areas of Home Space as tabs, and the display the panels render into: two items of the dock, in its order. */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun HomeTabs(
    areas: List<CockpitArea>,
    selected: CockpitArea?,
    dashboardViewModel: DashboardViewModel,
    onSelect: (CockpitArea) -> Unit,
) {
    AreaTabs(areas, selected, onSelect, modifier = Modifier.dockRank(DockRank.TABS))
    // The dock never named the display backend the panels render into. It is there when there is room for it.
    DockWhole(modifier = Modifier.dockRank(DockRank.DISPLAY)) {
        val displayBackend by dashboardViewModel.uiState.collectSliceWithLifecycle { it.displayBackend }
        DisplayBackendPill(displayBackend)
    }
}

/** What can lie over the areas of the phone and of Home Space. */
private enum class CoverPage { MEDIA, SETTINGS }

/** An area with Media or Settings over it. Everything is part of the panel, so nothing here opens a window. */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun CockpitPages(
    cover: CoverPage?,
    settings: SettingsState,
    dashboardViewModel: DashboardViewModel,
    streamViewModel: StreamViewModel,
    onLeaveMedia: () -> Unit,
    pictureUnder: Boolean,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    PageOver(
        page = cover,
        sameWhen = { it },
        keysBack = pictureUnder,
        modifier = modifier,
        pageContent = { page ->
            when (page) {
                CoverPage.SETTINGS -> SettingsPanel(dashboardViewModel, streamViewModel, settings, showProblem = false)
                CoverPage.MEDIA -> {
                    val mediaHost = LocalEmbeddedMediaHost.current
                    // A video that was started in here does not go on after it is closed.
                    DisposableEffect(mediaHost) { onDispose { mediaHost.pauseVideo() } }
                    MediaArea(
                        host = mediaHost,
                        // Media covers the panel here, so its video plays in place with no other place to enlarge to.
                        state = EmbeddedMediaState(
                            placement = MediaPlacement.COMPACT,
                            hasVideo = mediaHost.hasVideo(),
                            canPlayVideo = true,
                            canResize = false,
                            onOpenSettings = { settings.open(SettingsSection.MEDIA) },
                            onToggleExpand = {},
                        ),
                        onBack = onLeaveMedia,
                    )
                }
            }
        },
        content = content,
    )
}
