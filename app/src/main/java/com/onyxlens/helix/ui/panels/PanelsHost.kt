package com.onyxlens.helix.ui.panels

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.rememberNavigationSuiteScaffoldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.xr.compose.platform.LocalSpatialCapabilities
import com.onyxlens.helix.ui.cockpit.CockpitDock
import com.onyxlens.helix.ui.dashboard.DisplayBackendPill
import com.onyxlens.helix.ui.cockpit.DockTouchTarget
import com.onyxlens.helix.ui.cockpit.EmbeddedMediaState
import com.onyxlens.helix.ui.cockpit.LiveStreamStatusChip
import com.onyxlens.helix.ui.cockpit.LocalEmbeddedMediaHost
import com.onyxlens.helix.ui.cockpit.MediaPlacement
import com.onyxlens.helix.ui.cockpit.PanelCorner
import com.onyxlens.helix.ui.parts.HelixMenuHost
import com.onyxlens.helix.ui.spatial.AndroidXrCockpitScreen
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.MonitoringViewModel
import com.onyxlens.helix.ui.state.SpatialViewModel
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.stream.StreamControls
import com.onyxlens.helix.ui.stream.streamControlsVisibility
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import com.onyxlens.helix.ui.theme.HelixHeader
import com.onyxlens.helix.ui.theme.HelixEdge
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixMotion
import com.onyxlens.helix.ui.theme.HelixPanel
import com.onyxlens.helix.ui.theme.rememberReducedMotion
import com.onyxlens.helix.ui.workspace.WorkspaceLinks

/** Width at which phone/tablet layouts switch to the terminal + right-wing two-pane split. */
private val WIDE_BREAKPOINT = 840.dp

private val PanelNavStateSaver = listSaver<PanelNavState, Int>(
    save = { it.toSaveable() },
    restore = { PanelNavState.fromSaveable(it) ?: PanelNavState() },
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
) {
    HelixMenuHost(modifier = modifier) {
        PanelsLayouts(
            dashboardViewModel = dashboardViewModel,
            terminalViewModel = terminalViewModel,
            workspaceViewModel = workspaceViewModel,
            streamViewModel = streamViewModel,
            spatialViewModel = spatialViewModel,
            initialArea = initialArea,
            onDetachWindow = onDetachWindow,
            onRequestFullSpace = onRequestFullSpace,
            onRequestHomeSpace = onRequestHomeSpace,
            monitoringViewModel = monitoringViewModel,
            onOpenTrackpad = onOpenTrackpad,
        )
    }
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun PanelsLayouts(
    dashboardViewModel: DashboardViewModel,
    terminalViewModel: TerminalViewModel,
    workspaceViewModel: WorkspaceViewModel,
    streamViewModel: StreamViewModel,
    spatialViewModel: SpatialViewModel,
    initialArea: CockpitArea,
    onDetachWindow: (String) -> Unit,
    onRequestFullSpace: () -> Unit,
    onRequestHomeSpace: () -> Unit,
    monitoringViewModel: MonitoringViewModel?,
    onOpenTrackpad: (() -> Unit)?,
) {
    val inFullSpace = LocalSpatialCapabilities.current.isSpatialUiEnabled
    // Single nav state for every layout so tabs survive Home Space <-> Full Space switches.
    var nav by rememberSaveable(initialArea, stateSaver = PanelNavStateSaver) {
        mutableStateOf(PanelNavState(area = initialArea))
    }
    var showSession by rememberSaveable { mutableStateOf(false) }
    var showMedia by rememberSaveable { mutableStateOf(false) }
    val mediaHost = LocalEmbeddedMediaHost.current
    val mediaAvailable = mediaHost.isAvailable()
    var showAlerts by rememberSaveable { mutableStateOf(false) }
    // 2D / Home Space media: the same slot content as Full Space, in a dialog (video needs Full Space).
    if (showMedia && !inFullSpace && mediaAvailable) {
        Dialog(
            onDismissRequest = { showMedia = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(
                color = HelixPanel,
                shape = RoundedCornerShape(PanelCorner),
                border = HelixEdge.Panel,
                modifier = Modifier.fillMaxWidth(0.92f).fillMaxHeight(0.85f),
            ) {
                mediaHost.Content(
                    EmbeddedMediaState(
                        placement = MediaPlacement.COMPACT,
                        hasVideo = false,
                        canPlayVideo = false,
                        onOpenSettings = { showMedia = false; showSession = true },
                        onToggleExpand = {},
                    ),
                    Modifier.fillMaxSize(),
                )
            }
        }
    }
    if (showAlerts && !inFullSpace) {
        Dialog(
            onDismissRequest = { showAlerts = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(
                color = HelixPanel,
                shape = RoundedCornerShape(PanelCorner),
                border = HelixEdge.Panel,
                modifier = Modifier.fillMaxWidth(0.94f).fillMaxHeight(0.88f),
            ) {
                androidx.compose.foundation.layout.Column(modifier = Modifier.fillMaxSize()) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        IconButton(onClick = { showAlerts = false }, modifier = Modifier.size(DockTouchTarget)) {
                            Icon(HelixIcons.Close, contentDescription = "Close alerts")
                        }
                        androidx.compose.material3.Text(
                            "Alerts",
                            style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                        )
                    }
                    AlertsTab(
                        dashboardViewModel = dashboardViewModel,
                        monitoringViewModel = monitoringViewModel,
                        onOpenHostTerminal = { host ->
                            if (host.enableTerminal) {
                                terminalViewModel.openHostSshTab(host)
                                nav = nav.showTerminal()
                                showAlerts = false
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
    if (showSession && !inFullSpace) {
        SessionDialog(
            dashboardViewModel = dashboardViewModel,
            onClose = { showSession = false },
        )
    }
    if (inFullSpace) {
        AndroidXrCockpitScreen(
            nav = nav,
            onNavChange = { nav = it },
            showSession = showSession,
            onShowSession = { showSession = it },
            spatialViewModel = spatialViewModel,
            dashboardViewModel = dashboardViewModel,
            streamViewModel = streamViewModel,
            terminalViewModel = terminalViewModel,
            workspaceViewModel = workspaceViewModel,
            monitoringViewModel = monitoringViewModel,
            onDetachWindow = onDetachWindow,
            onRequestFullSpace = onRequestFullSpace,
            onRequestHomeSpace = onRequestHomeSpace,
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
    // Phone or tablet in landscape with a stream running: system bars and bottom navigation step aside.
    val immersive = landscapeImmersive(phone, screenWidthDp, screenHeightDp, streaming, nav.area)
    var immersiveChromeShown by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(immersive) { if (immersive) immersiveChromeShown = false }
    val hideChrome = immersive && !immersiveChromeShown
    // Detach rows exist only in Home Space; the Trackpad row only while URXR glasses are connected.
    val overflowEntries = overflowMenuEntries(
        canDetach = !phone,
        hasSession = true,
        hasTrackpad = onOpenTrackpad != null,
    )
    val onOverflow: (OverflowEntry) -> Unit = { entry ->
        when (entry.action) {
            OverflowAction.DETACH -> entry.panelId?.let { onDetachWindow(it) }
            OverflowAction.SESSION -> showSession = true
            OverflowAction.REFRESH -> {
                dashboardViewModel.refreshHomelabData()
                workspaceViewModel.refresh()
            }
            OverflowAction.TRACKPAD -> onOpenTrackpad?.invoke()
            OverflowAction.SIGN_OUT -> dashboardViewModel.signOut()
        }
    }

    // The one 56dp header: the same dock as Full Space / URXR, spanning the width. Home Space puts the area tabs on
    // the left; the phone puts the status chip there and uses the bottom bar for areas. While streaming it also
    // holds the HUD (Keys, Clipboard, Disconnect), so nothing is drawn over the video.
    @Composable
    fun header(areaTabs: Boolean) {
        // Icon-only items on narrow screens, and in Home Space while the HUD joins the row.
        val compactDock = dockCompact(screenWidthDp, streaming)
        // A tight phone header moves the HUD to its own row so the status chip keeps its width.
        val controlsOwnRow = streamControlsPlacement(screenWidthDp, streaming, phone) == StreamControlsPlacement.OWN_ROW
        val alertSummary = monitoringViewModel?.uiState?.collectSliceWithLifecycle {
            it.activeAlertCount to it.hasCriticalAlerts
        }?.value ?: (0 to false)
        val tabsSlot: @Composable () -> Unit = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AreaTabs(CockpitArea.entries, nav.area, onSelect = { nav = nav.selectArea(it) })
                // The dock never named the display backend the panels render into. Phones keep the space for tabs.
                if (!phone && screenWidthDp >= 720) {
                    val displayBackend by dashboardViewModel.uiState.collectSliceWithLifecycle {
                        it.displayBackend
                    }
                    DisplayBackendPill(displayBackend)
                }
            }
        }
        val controlsSlot: @Composable () -> Unit = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StreamControls(streamViewModel, compact = screenWidthDp < 1100)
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
                mediaSelected = showMedia,
                onToggleMedia = if (areaTabs && mediaAvailable) {
                    { showMedia = !showMedia }
                } else null,
                alertCount = alertSummary.first,
                hasCriticalAlerts = alertSummary.second,
                alertsSelected = showAlerts,
                onOpenAlerts = { showAlerts = true },
                streamChipContent = { LiveStreamStatusChip(streamViewModel.uiState, network) },
                onToggleSpace = if (isAndroidXr) onRequestFullSpace else null,
                inFullSpace = false,
                compact = compactDock,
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
        CenterPanel(
            streamViewModel = streamViewModel,
            dashboardViewModel = dashboardViewModel,
            monitoringViewModel = monitoringViewModel,
            modifier = m,
            phone = phone,
        )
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
                stream = { host ->
                    streamViewModel.selectHost(host)
                    nav = nav.selectArea(CockpitArea.STREAM)
                },
            ),
            modifier = m,
        )
    }

    if (isAndroidXr) {
        // Android XR Home Space: ONE panel, the three areas as top-level tabs.
        Column(modifier = Modifier.fillMaxSize()) {
            header(areaTabs = true)
            when (nav.area) {
                CockpitArea.STREAM -> center(Modifier.weight(1f))
                CockpitArea.TERMINAL -> terminal(Modifier.weight(1f))
                CockpitArea.WORKSPACE -> rightWing(Modifier.weight(1f))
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
            CockpitArea.entries.forEach { area ->
                item(
                    icon = { Icon(area.icon(), contentDescription = area.title) },
                    label = { androidx.compose.material3.Text(area.title) },
                    selected = nav.area == area,
                    onClick = { nav = nav.selectArea(area) },
                )
            }
            // Media is not an area: it opens the media dialog, so it is selected while that dialog shows.
            if (mediaAvailable) {
                item(
                    icon = { Icon(HelixIcons.Media, contentDescription = "Media") },
                    label = { androidx.compose.material3.Text("Media") },
                    selected = showMedia,
                    onClick = { showMedia = !showMedia },
                )
            }
        },
        modifier = Modifier.fillMaxSize(),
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
            BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
                val wide = maxWidth >= WIDE_BREAKPOINT
                if (wide && nav.isSplitArea) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        terminal(Modifier.weight(1f))
                        rightWing(Modifier.weight(1f))
                    }
                } else {
                    when (nav.area) {
                        CockpitArea.STREAM -> center(Modifier.fillMaxSize())
                        CockpitArea.TERMINAL -> terminal(Modifier.fillMaxSize())
                        CockpitArea.WORKSPACE -> rightWing(Modifier.fillMaxSize())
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
