package com.onyxlens.helix.ui.spatial

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.xr.compose.platform.LocalSpatialCapabilities
import androidx.xr.compose.spatial.Orbiter
import androidx.xr.compose.spatial.OrbiterDefaults
import androidx.xr.compose.spatial.OrbiterPosition
import androidx.xr.compose.spatial.Subspace
import androidx.xr.compose.subspace.SpatialPanel
import androidx.xr.compose.subspace.layout.SubspaceModifier
import androidx.xr.compose.subspace.layout.height
import androidx.xr.compose.subspace.layout.movable
import androidx.xr.compose.subspace.layout.offset
import androidx.xr.compose.subspace.layout.resizable
import androidx.xr.compose.subspace.layout.rotate
import androidx.xr.compose.subspace.layout.width
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.core.spatial.SpatialPanelId
import com.onyxlens.helix.ui.cockpit.CockpitDock
import com.onyxlens.helix.ui.cockpit.DockTouchTarget
import com.onyxlens.helix.ui.cockpit.MediaSlotMode
import com.onyxlens.helix.ui.cockpit.CompactSlotKind
import com.onyxlens.helix.ui.cockpit.EmbeddedMediaState
import com.onyxlens.helix.ui.cockpit.LocalEmbeddedMediaHost
import com.onyxlens.helix.ui.cockpit.MediaPlacement
import com.onyxlens.helix.ui.cockpit.mediaSlotLayout
import com.onyxlens.helix.ui.cockpit.PanelCorner
import com.onyxlens.helix.ui.cockpit.dockStreamChip
import com.onyxlens.helix.ui.cockpit.mediaSlotMode
import com.onyxlens.helix.ui.cockpit.sidePanelVisible
import com.onyxlens.helix.ui.panels.CenterPanel
import com.onyxlens.helix.ui.panels.ErrorBanner
import com.onyxlens.helix.ui.panels.NetworkLocation
import com.onyxlens.helix.ui.panels.NetworkLocationClassifier
import com.onyxlens.helix.ui.panels.OverflowAction
import com.onyxlens.helix.ui.panels.OverflowEntry
import com.onyxlens.helix.ui.panels.OverflowMenuButton
import com.onyxlens.helix.ui.panels.PanelNavState
import com.onyxlens.helix.ui.panels.RightTab
import com.onyxlens.helix.ui.panels.overflowMenuEntries
import com.onyxlens.helix.ui.panels.RightWingPanel
import com.onyxlens.helix.ui.panels.SessionPanel
import com.onyxlens.helix.ui.panels.TerminalPanel
import com.onyxlens.helix.ui.panels.rememberNetworkLocation
import com.onyxlens.helix.ui.state.DashboardUiState
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.MonitoringUiState
import com.onyxlens.helix.ui.state.MonitoringViewModel
import com.onyxlens.helix.ui.state.SpatialUiState
import com.onyxlens.helix.ui.state.SpatialViewModel
import com.onyxlens.helix.ui.state.StreamUiState
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalUiState
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.WorkspaceUiState
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.stream.StreamControls
import com.onyxlens.helix.ui.stream.isInAppStreaming
import com.onyxlens.helix.ui.stream.streamControlsVisibility
import com.onyxlens.helix.ui.theme.CockpitBackground
import com.onyxlens.helix.ui.theme.CyanPrimary
import com.onyxlens.helix.ui.theme.OnCyanPrimary

/** Small media slot below the centre panel: music card, mini video, or the stream while watching. */
private const val SLOT_WIDTH_DP = 640
private const val MUSIC_SLOT_HEIGHT_DP = 420
private const val VIDEO_MINI_HEIGHT_DP = 360
private const val VIDEO_MINI_PANEL_HEIGHT_DP = VIDEO_MINI_HEIGHT_DP + 72
private const val SLOT_GAP_DP = 24

@Composable
fun AndroidXrCockpitScreen(
    spatialViewModel: SpatialViewModel,
    spatialUiState: SpatialUiState,
    dashboardViewModel: DashboardViewModel,
    dashboardUiState: DashboardUiState,
    streamViewModel: StreamViewModel,
    streamUiState: StreamUiState,
    terminalViewModel: TerminalViewModel,
    terminalUiState: TerminalUiState,
    workspaceViewModel: WorkspaceViewModel,
    workspaceUiState: WorkspaceUiState,
    // Hoisted by HelixPanelsHost so tabs survive Home Space <-> Full Space switches.
    nav: PanelNavState,
    onNavChange: (PanelNavState) -> Unit,
    showSession: Boolean,
    onShowSession: (Boolean) -> Unit,
    onDetachWindow: (String) -> Unit,
    onRequestFullSpace: () -> Unit = { spatialViewModel.setFullSpace() },
    onRequestHomeSpace: () -> Unit = { spatialViewModel.setHomeSpace() },
    monitoringViewModel: MonitoringViewModel? = null,
    monitoringUiState: MonitoringUiState = MonitoringUiState(),
    modifier: Modifier = Modifier,
) {
    // Full Space only. Home Space (single tabbed panel) is rendered by HelixPanelsHost.
    val inFullSpace = LocalSpatialCapabilities.current.isSpatialUiEnabled
    if (!inFullSpace) return

    val isActivelyStreaming = isInAppStreaming(streamUiState.streamState)

    val mediaHost = LocalEmbeddedMediaHost.current
    val hasVideo = mediaHost.hasVideo()

    // State B ("Watching") is entered with Expand and left with Shrink / Swap back or when playback stops.
    var watching by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(hasVideo) { if (!hasVideo) watching = false }
    val mode = mediaSlotMode(hasVideo = hasVideo, watching = watching)

    val centerWidthDp = streamUiState.config.resolution.spatialPanelWidthDp(
        videoHeightDp = 780,
        chromeHorizontalDp = 0,
        minWidthDp = 1120,
        maxWidthDp = 1680,
    )
    val centerHeightDp = if (mode == MediaSlotMode.WATCHING) centerWidthDp * 9 / 16 else 780
    val wingWidthDp = 660
    val wingHeightDp = 680
    val wingOffsetXDp = streamUiState.config.resolution.spatialWingOffsetXDp(
        centerWidthDp = centerWidthDp,
        wingWidthDp = wingWidthDp,
    )
    val slotTopDp = -(centerHeightDp / 2 + SLOT_GAP_DP)

    // Panels missing from the map are treated as visible. Terminal and Workspace step aside while watching.
    val centerVisible = spatialUiState.panels[SpatialPanelId.CENTER_DESKTOP]?.visible != false
    val leftRequested = spatialUiState.panels[SpatialPanelId.LEFT_TERMINAL]?.visible != false
    val rightRequested = spatialUiState.panels[SpatialPanelId.RIGHT_WORKSPACE]?.visible != false
    val leftVisible = sidePanelVisible(leftRequested, mode)
    val rightVisible = sidePanelVisible(rightRequested, mode)
    // Media is off by default: missing from the map means hidden.
    val mediaVisible = spatialUiState.panels[SpatialPanelId.FLOATING_MEDIA]?.visible == true
    val mediaAvailable = mediaHost.isAvailable()
    val slotLayout = mediaSlotLayout(mode, mediaVisible, mediaAvailable, mediaHost.providesOwnVideoSurface)

    // Keep Orbiter subcomposition reading fresh nav state & callbacks (Orbiter lambdas can capture stale closures).
    val currentNav by rememberUpdatedState(nav)
    val currentOnNavChange by rememberUpdatedState(onNavChange)
    val currentOnRequestHomeSpace by rememberUpdatedState(onRequestHomeSpace)
    val currentOnShowSession by rememberUpdatedState(onShowSession)
    var showAlertsPanel by rememberSaveable { mutableStateOf(false) }
    val slotState = { placement: MediaPlacement ->
        EmbeddedMediaState(
            placement = placement,
            hasVideo = hasVideo,
            canPlayVideo = true,
            onOpenSettings = { currentOnShowSession(true) },
            onToggleExpand = { watching = placement == MediaPlacement.COMPACT },
        )
    }
    val context = LocalContext.current

    val location = rememberNetworkLocation(
        probeHost = NetworkLocationClassifier.hostOf(dashboardUiState.authState.config.termixBaseUrl)
            .ifBlank { NetworkLocationClassifier.DEFAULT_HOST },
    )
    val network = location.takeIf { it != NetworkLocation.CHECKING }?.label
    val streamingNow = streamControlsVisibility(streamUiState.streamState).any
    val controlsSlot: @Composable () -> Unit = { StreamControls(streamViewModel, streamUiState, compact = false) }
    // Full Space has no Detach or Trackpad rows; Session opens the settings panel in place of Alerts.
    val overflowEntries = overflowMenuEntries(canDetach = false, hasSession = true, hasTrackpad = false)
    val onOverflow: (OverflowEntry) -> Unit = { entry ->
        when (entry.action) {
            OverflowAction.SESSION -> {
                currentOnShowSession(true)
                showAlertsPanel = false
            }
            OverflowAction.REFRESH -> dashboardViewModel.refreshHomelabData()
            OverflowAction.SIGN_OUT -> dashboardViewModel.signOut()
            OverflowAction.DETACH, OverflowAction.TRACKPAD -> Unit
        }
    }

    Subspace(modifier = SubspaceModifier) {
        // 1. Centre slot. Normally the Moonlight stream; while watching it is a transparent control layer over the
        // video surface. The pill dock Orbiter always hangs off this panel.
        if (centerVisible) SpatialPanel(
            modifier = SubspaceModifier
                .width(centerWidthDp.dp)
                .height(centerHeightDp.dp)
                .offset(0.dp, 0.dp, 0.dp)
                .movable()
                .resizable(),
        ) {
            val panelColor = if (mode == MediaSlotMode.WATCHING) Color.Transparent else CockpitBackground
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = panelColor,
                shape = RoundedCornerShape(if (isActivelyStreaming && mode != MediaSlotMode.WATCHING) 0.dp else PanelCorner),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    if (slotLayout.centerHostContent) {
                        mediaHost.Content(slotState(MediaPlacement.CENTER), Modifier.fillMaxSize())
                    } else {
                        // Chrome-free: just the video well (and its launch card). Status and controls are in the dock.
                        CenterPanel(
                            streamViewModel = streamViewModel,
                            streamUiState = streamUiState,
                            dashboardViewModel = dashboardViewModel,
                            dashboardUiState = dashboardUiState,
                            modifier = Modifier.fillMaxSize(),
                            hostUpByKey = monitoringUiState.snapshot.hostUpByKey,
                        )
                    }

                    // The ONE dock (top-centre Orbiter; no bottom orbiter to avoid Android XR system bar collisions).
                    Orbiter(
                        position = OrbiterPosition.TopCenter(),
                        shape = OrbiterDefaults.Shape,
                    ) {
                      Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CockpitDock(
                            modifier = Modifier.padding(6.dp),
                            // Icon-only toggles while streaming, so the HUD controls fit beside them.
                            compact = streamingNow,
                            streamControls = if (streamingNow) controlsSlot else null,
                            overflow = { OverflowMenuButton(overflowEntries, onOverflow) },
                            terminalSelected = leftVisible,
                            onToggleTerminal = { spatialViewModel.togglePanel(SpatialPanelId.LEFT_TERMINAL) },
                            workspaceSelected = rightVisible,
                            onToggleWorkspace = { spatialViewModel.togglePanel(SpatialPanelId.RIGHT_WORKSPACE) },
                            mediaSelected = mediaVisible || mode == MediaSlotMode.WATCHING,
                            onToggleMedia = if (mediaAvailable) {
                                { spatialViewModel.togglePanel(SpatialPanelId.FLOATING_MEDIA) }
                            } else null,
                            alertCount = monitoringUiState.activeAlertCount,
                            hasCriticalAlerts = monitoringUiState.hasCriticalAlerts,
                            alertsSelected = showAlertsPanel,
                            // Alerts and Settings share the same spot (780x580 at x=0), so opening one closes the other.
                            onOpenAlerts = {
                                showAlertsPanel = !showAlertsPanel
                                if (showAlertsPanel) currentOnShowSession(false)
                            },
                            streamChip = dockStreamChip(streamUiState, network),
                            onToggleSpace = { currentOnRequestHomeSpace() },
                            inFullSpace = true,
                        )
                        dashboardUiState.errorMessage?.let {
                            ErrorBanner(
                                message = it,
                                onDismiss = { dashboardViewModel.clearError() },
                                modifier = Modifier.widthIn(max = 480.dp),
                            )
                        }
                      }
                    }
                }
            }
        }

        // 2. Left Wing SpatialPanel: terminal (one tab row of open sessions, key bar)
        if (leftVisible) SpatialPanel(
            modifier = SubspaceModifier
                .width(wingWidthDp.dp)
                .height(wingHeightDp.dp)
                .offset((-wingOffsetXDp).dp, 0.dp, 80.dp)
                .rotate(0f, WING_YAW_DEGREES, 0f)
                .movable()
                .resizable(),
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = CockpitBackground,
                shape = RoundedCornerShape(PanelCorner),
            ) {
                TerminalPanel(
                    hostUpByKey = monitoringUiState.snapshot.hostUpByKey,
                    terminalViewModel = terminalViewModel,
                    terminalUiState = terminalUiState,
                    dashboardViewModel = dashboardViewModel,
                    dashboardUiState = dashboardUiState,
                    nav = currentNav,
                    onNavChange = currentOnNavChange,
                )
            }
        }

        // 3. Right Wing SpatialPanel: Workspace overview (hosts, needs attention, stacks)
        if (rightVisible) SpatialPanel(
            modifier = SubspaceModifier
                .width(wingWidthDp.dp)
                .height(wingHeightDp.dp)
                .offset(wingOffsetXDp.dp, 0.dp, 80.dp)
                .rotate(0f, -WING_YAW_DEGREES, 0f)
                .movable()
                .resizable(),
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = CockpitBackground,
                shape = RoundedCornerShape(PanelCorner),
            ) {
                RightWingPanel(
                    nav = currentNav,
                    onNavChange = currentOnNavChange,
                    dashboardViewModel = dashboardViewModel,
                    dashboardUiState = dashboardUiState,
                    workspaceViewModel = workspaceViewModel,
                    workspaceUiState = workspaceUiState,
                    monitoringViewModel = monitoringViewModel,
                    monitoringUiState = monitoringUiState,
                    onOpenAlerts = {
                        showAlertsPanel = true
                        currentOnShowSession(false)
                    },
                    onOpenDockerConsole = { hostId, hostName, containerId, containerName ->
                        terminalViewModel.openDockerConsoleTab(hostId, hostName, containerId, containerName)
                        spatialViewModel.togglePanel(SpatialPanelId.LEFT_TERMINAL, true)
                        currentOnNavChange(currentNav.showTerminal())
                    },
                    onOpenHostTerminal = { host ->
                        if (!host.enableTerminal) return@RightWingPanel
                        terminalViewModel.openHostSshTab(host)
                        spatialViewModel.togglePanel(SpatialPanelId.LEFT_TERMINAL, true)
                        currentOnNavChange(currentNav.showTerminal())
                    },
                )
            }
        }

        // 4. Front-floating SpatialPanel for the single Alerts view (avoids SurfaceView Dialog hole-punch collision)
        if (showAlertsPanel) SpatialPanel(
            modifier = SubspaceModifier
                .width(780.dp)
                .height(580.dp)
                .offset(0.dp, 0.dp, 160.dp)
                .movable()
                .resizable(),
        ) {
            Surface(
                color = CockpitBackground,
                shape = RoundedCornerShape(PanelCorner),
                modifier = Modifier.fillMaxSize(),
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surface)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        IconButton(onClick = { showAlertsPanel = false }, modifier = Modifier.size(DockTouchTarget)) {
                            Icon(Icons.Default.Close, contentDescription = "Close alerts")
                        }
                        Text(
                            text = "Homelab Alerts & Telemetry",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        )
                    }
                    RightWingPanel(
                        nav = currentNav.copy(rightTab = RightTab.ALERTS),
                        onNavChange = { updated -> currentOnNavChange(updated) },
                        dashboardViewModel = dashboardViewModel,
                        dashboardUiState = dashboardUiState,
                        workspaceViewModel = workspaceViewModel,
                        workspaceUiState = workspaceUiState,
                        monitoringViewModel = monitoringViewModel,
                        monitoringUiState = monitoringUiState,
                        onOpenDockerConsole = { hostId, hostName, containerId, containerName ->
                            terminalViewModel.openDockerConsoleTab(hostId, hostName, containerId, containerName)
                            spatialViewModel.togglePanel(SpatialPanelId.LEFT_TERMINAL, true)
                            currentOnNavChange(currentNav.showTerminal())
                            showAlertsPanel = false
                        },
                        onOpenHostTerminal = { host ->
                            if (!host.enableTerminal) return@RightWingPanel
                            terminalViewModel.openHostSshTab(host)
                            spatialViewModel.togglePanel(SpatialPanelId.LEFT_TERMINAL, true)
                            currentOnNavChange(currentNav.showTerminal())
                            showAlertsPanel = false
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // 5. Unified media slot.
        //   A (music): compact now-playing bar + source chips in a small panel under the centre slot.
        //   C (video): the slot expands to hold the embedded video host with its controls.
        //   B (watching): the video takes the centre slot and the Moonlight stream drops into the small slot.
        if (slotLayout.compact == CompactSlotKind.CONTENT) SpatialPanel(
            modifier = SubspaceModifier
                .width(SLOT_WIDTH_DP.dp)
                .height(MUSIC_SLOT_HEIGHT_DP.dp)
                .offset(0.dp, (slotTopDp - MUSIC_SLOT_HEIGHT_DP / 2).dp, 10.dp)
                .movable()
                .resizable(),
        ) {
            Surface(color = CockpitBackground, shape = RoundedCornerShape(PanelCorner), modifier = Modifier.fillMaxSize()) {
                mediaHost.Content(slotState(MediaPlacement.COMPACT), Modifier.fillMaxSize())
            }
        }
        // A host that draws its own video (an embedded client) gets a video-height panel instead of Helix's surface.
        if (slotLayout.compact == CompactSlotKind.CONTENT_WITH_VIDEO) SpatialPanel(
            modifier = SubspaceModifier
                .width(SLOT_WIDTH_DP.dp)
                .height(VIDEO_MINI_PANEL_HEIGHT_DP.dp)
                .offset(0.dp, (slotTopDp - VIDEO_MINI_PANEL_HEIGHT_DP / 2).dp, 10.dp)
                .movable()
                .resizable(),
        ) {
            Surface(color = CockpitBackground, shape = RoundedCornerShape(PanelCorner), modifier = Modifier.fillMaxSize()) {
                mediaHost.Content(slotState(MediaPlacement.COMPACT), Modifier.fillMaxSize())
            }
        }
        // State B: the Moonlight stream drops into the small slot with a Swap back control.
        if (slotLayout.streamInSlot) SpatialPanel(
            modifier = SubspaceModifier
                .width(SLOT_WIDTH_DP.dp)
                .height(VIDEO_MINI_HEIGHT_DP.dp)
                .offset(0.dp, (slotTopDp - VIDEO_MINI_HEIGHT_DP / 2).dp, 10.dp)
                .movable()
                .resizable(),
        ) {
            Surface(color = CockpitBackground, shape = RoundedCornerShape(PanelCorner), modifier = Modifier.fillMaxSize()) {
                Box(modifier = Modifier.fillMaxSize()) {
                    CenterPanel(
                        streamViewModel = streamViewModel,
                        streamUiState = streamUiState,
                        dashboardViewModel = dashboardViewModel,
                        dashboardUiState = dashboardUiState,
                        modifier = Modifier.fillMaxSize(),
                        hostUpByKey = monitoringUiState.snapshot.hostUpByKey,
                    )
                    Button(
                        onClick = { watching = false },
                        colors = ButtonDefaults.buttonColors(containerColor = CyanPrimary, contentColor = OnCyanPrimary),
                        shape = RoundedCornerShape(PanelCorner),
                        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).height(DockTouchTarget),
                    ) {
                        Icon(Icons.Default.SwapHoriz, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text("Swap back", fontSize = 13.sp, modifier = Modifier.padding(start = 6.dp))
                    }
                }
            }
        }

        if (showSession) SpatialPanel(
            modifier = SubspaceModifier
                .width(780.dp)
                .height(580.dp)
                .offset(0.dp, 0.dp, 180.dp)
                .movable()
                .resizable(),
        ) {
            Surface(
                color = MaterialTheme.colorScheme.background,
                shape = RoundedCornerShape(PanelCorner),
                modifier = Modifier.fillMaxSize(),
            ) {
                SessionPanel(
                    dashboardViewModel = dashboardViewModel,
                    dashboardUiState = dashboardUiState,
                    onClose = { currentOnShowSession(false) },
                )
            }
        }
    }
}
