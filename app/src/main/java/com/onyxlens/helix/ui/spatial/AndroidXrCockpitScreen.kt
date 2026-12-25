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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import androidx.xr.compose.platform.LocalSpatialCapabilities
import androidx.xr.compose.spatial.Orbiter
import androidx.xr.compose.spatial.OrbiterDefaults
import androidx.xr.compose.spatial.OrbiterPosition
import androidx.xr.compose.spatial.Subspace
import androidx.xr.compose.subspace.SpatialPanel
import androidx.xr.compose.subspace.layout.ResizePolicy
import androidx.xr.compose.subspace.layout.SpatialResizeEventType
import androidx.xr.compose.subspace.layout.SubspaceModifier
import androidx.xr.compose.subspace.layout.height
import androidx.xr.compose.subspace.layout.movable
import androidx.xr.compose.subspace.layout.offset
import androidx.xr.compose.subspace.layout.resizable
import androidx.xr.compose.subspace.layout.rotate
import androidx.xr.compose.subspace.layout.width
import androidx.xr.compose.unit.DpVolumeSize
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
import com.onyxlens.helix.ui.cockpit.LiveStreamStatusChip
import com.onyxlens.helix.ui.cockpit.mediaSlotMode
import com.onyxlens.helix.ui.cockpit.sidePanelVisible
import com.onyxlens.helix.ui.house.HousePanel
import com.onyxlens.helix.ui.house.LocalHouseEnabled
import com.onyxlens.helix.ui.panels.CenterPanel
import com.onyxlens.helix.ui.panels.ErrorBanner
import com.onyxlens.helix.ui.panels.NetworkLocation
import com.onyxlens.helix.ui.panels.NetworkLocationClassifier
import com.onyxlens.helix.ui.panels.OverflowAction
import com.onyxlens.helix.ui.panels.OverflowEntry
import com.onyxlens.helix.ui.panels.OverflowMenuButton
import com.onyxlens.helix.ui.panels.PanelNavState
import com.onyxlens.helix.ui.panels.overflowMenuEntries
import com.onyxlens.helix.ui.panels.RightWing
import com.onyxlens.helix.ui.panels.RightWingPanel
import com.onyxlens.helix.ui.panels.SessionPanel
import com.onyxlens.helix.ui.panels.TerminalPanel
import com.onyxlens.helix.ui.panels.rememberNetworkLocation
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.MonitoringViewModel
import com.onyxlens.helix.ui.state.SpatialViewModel
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.stream.StreamControls
import com.onyxlens.helix.ui.stream.isInAppStreaming
import com.onyxlens.helix.ui.stream.isStreamUnderWay
import com.onyxlens.helix.ui.stream.settingsInUse
import com.onyxlens.helix.ui.stream.streamControlsVisibility
import com.onyxlens.helix.ui.theme.HelixAction
import com.onyxlens.helix.ui.theme.HelixEdge
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixOnAction
import com.onyxlens.helix.ui.theme.HelixPanel
import com.onyxlens.helix.ui.workspace.WorkspaceLinks
import kotlin.math.roundToInt

/** Small media slot below the centre panel: music card, mini video, or the stream while watching. */
internal const val SLOT_WIDTH_DP = 640
private const val MUSIC_SLOT_HEIGHT_DP = 420
private const val VIDEO_MINI_HEIGHT_DP = 360
private const val VIDEO_MINI_PANEL_HEIGHT_DP = VIDEO_MINI_HEIGHT_DP + 72
private const val SLOT_GAP_DP = 24

@Composable
fun AndroidXrCockpitScreen(
    spatialViewModel: SpatialViewModel,
    dashboardViewModel: DashboardViewModel,
    streamViewModel: StreamViewModel,
    terminalViewModel: TerminalViewModel,
    workspaceViewModel: WorkspaceViewModel,
    // Hoisted by HelixPanelsHost so tabs survive Home Space <-> Full Space switches.
    nav: PanelNavState,
    onNavChange: (PanelNavState) -> Unit,
    showSession: Boolean,
    onShowSession: (Boolean) -> Unit,
    onDetachWindow: (String) -> Unit,
    onRequestFullSpace: () -> Unit = { spatialViewModel.setFullSpace() },
    onRequestHomeSpace: () -> Unit = { spatialViewModel.setHomeSpace() },
    monitoringViewModel: MonitoringViewModel? = null,
    modifier: Modifier = Modifier,
) {
    // Full Space only. Home Space (single tabbed panel) is rendered by HelixPanelsHost.
    val inFullSpace = LocalSpatialCapabilities.current.isSpatialUiEnabled
    if (!inFullSpace) return

    val spatialUiState by spatialViewModel.uiState.collectAsStateWithLifecycle()
    val streamLayout by streamViewModel.uiState.collectSliceWithLifecycle {
        Triple(
            isInAppStreaming(it.streamState),
            it.streamState.settingsInUse(it.config).resolution,
            streamControlsVisibility(it.streamState).any,
        )
    }
    val isActivelyStreaming = streamLayout.first
    val resolution = streamLayout.second
    val streamingNow = streamLayout.third
    val streamUnderWay by streamViewModel.uiState.collectSliceWithLifecycle { isStreamUnderWay(it.streamState) }

    val mediaHost = LocalEmbeddedMediaHost.current
    val hasVideo = mediaHost.hasVideo()

    // State B ("Watching") is entered with Enlarge and left with Shrink, with the video page, or when a stream starts.
    var watching by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(streamUnderWay) { if (streamUnderWay) watching = false }
    val pageOpen = mediaHost.pageOpen
    LaunchedEffect(pageOpen) { if (!pageOpen) watching = false }
    // The video stops with the screen it is on, also when Full Space is left.
    DisposableEffect(mediaHost) { onDispose { mediaHost.pauseVideo() } }
    // At once, not after the effect above: a frame without the small panel would end the video that moves into it.
    val enlarged = watching && !streamUnderWay
    val mode = mediaSlotMode(hasVideo = hasVideo, watching = enlarged)

    val streamSized by streamViewModel.uiState.collectSliceWithLifecycle { needsStreamSize(it.streamState) }

    // Panels missing from the map are treated as visible. Terminal and Workspace step aside while watching.
    val centerVisible = spatialUiState.panels[SpatialPanelId.CENTER_DESKTOP]?.visible != false
    val leftRequested = spatialUiState.panels[SpatialPanelId.LEFT_TERMINAL]?.visible != false
    val rightRequested = spatialUiState.panels[SpatialPanelId.RIGHT_WORKSPACE]?.visible != false
    val leftVisible = sidePanelVisible(leftRequested, mode)
    // Media is off by default: missing from the map means hidden.
    val mediaVisible = spatialUiState.panels[SpatialPanelId.FLOATING_MEDIA]?.visible == true
    val mediaAvailable = mediaHost.isAvailable()
    val slotLayout = mediaSlotLayout(
        mode = mode,
        mediaVisible = mediaVisible,
        available = mediaAvailable,
        hostProvidesOwnSurface = mediaHost.providesOwnVideoSurface,
        streaming = streamUnderWay,
    )
    LaunchedEffect(mediaVisible) {
        if (!mediaVisible) {
            watching = false
            mediaHost.pauseVideo()
        }
    }

    // Keep Orbiter subcomposition reading fresh nav state & callbacks (Orbiter lambdas can capture stale closures).
    val currentNav by rememberUpdatedState(nav)
    val currentOnNavChange by rememberUpdatedState(onNavChange)
    val rightItems = RightWingItems(nav, rightRequested, mode) { next, wingVisible ->
        spatialViewModel.togglePanel(SpatialPanelId.RIGHT_WORKSPACE, wingVisible)
        currentOnNavChange(next)
    }
    val currentRightItems by rememberUpdatedState(rightItems)
    val currentOnRequestHomeSpace by rememberUpdatedState(onRequestHomeSpace)
    val currentOnShowSession by rememberUpdatedState(onShowSession)
    val slotState = { placement: MediaPlacement ->
        EmbeddedMediaState(
            placement = placement,
            hasVideo = hasVideo,
            canPlayVideo = true,
            pageInCentre = placement == MediaPlacement.COMPACT && enlarged,
            // While a stream runs, the centre stays with it.
            canResize = placement == MediaPlacement.CENTER || !streamUnderWay,
            onOpenSettings = { currentOnShowSession(true) },
            onToggleExpand = { watching = placement == MediaPlacement.COMPACT },
        )
    }

    val termixBaseUrl by dashboardViewModel.uiState.collectSliceWithLifecycle {
        it.authState.config.termixBaseUrl
    }
    val errorMessage by dashboardViewModel.uiState.collectSliceWithLifecycle { it.errorMessage }
    val alertSummary = monitoringViewModel?.uiState?.collectSliceWithLifecycle {
        it.activeAlertCount to it.hasCriticalAlerts
    }?.value ?: (0 to false)

    val location = rememberNetworkLocation(
        probeHost = NetworkLocationClassifier.hostOf(termixBaseUrl)
            .ifBlank { NetworkLocationClassifier.DEFAULT_HOST },
    )
    val network = location.takeIf { it != NetworkLocation.CHECKING }?.label
    val houseEnabled = LocalHouseEnabled.current
    val controlsSlot: @Composable () -> Unit = { StreamControls(streamViewModel, compact = false) }
    // Full Space has no Detach or Trackpad rows.
    val overflowEntries = overflowMenuEntries(canDetach = false, hasSession = true, hasTrackpad = false)
    val onOverflow: (OverflowEntry) -> Unit = { entry ->
        when (entry.action) {
            OverflowAction.SESSION -> {
                currentOnShowSession(true)
            }
            OverflowAction.REFRESH -> {
                dashboardViewModel.refreshHomelabData()
                workspaceViewModel.refresh()
            }
            OverflowAction.SIGN_OUT -> dashboardViewModel.signOut()
            OverflowAction.DETACH, OverflowAction.TRACKPAD -> Unit
        }
    }

    Subspace(modifier = SubspaceModifier) {
        // In here, so that growing does not run the whole screen again for every frame.
        val watchingNow = mode == MediaSlotMode.WATCHING
        val centre = rememberCentrePanel(
            target = centreSize(resolution, watching = watchingNow, streaming = streamSized),
            watching = watchingNow,
        )
        // The size that is drawn, also after a resize by hand: the wings and the media slot stay clear of it.
        val wingOffsetXDp = resolution.spatialWingOffsetXDp(
            centerWidthDp = widthBetweenWingsDp(centre.size.widthDp),
            wingWidthDp = WING_WIDTH_DP,
        )
        val slotTopDp = -(centre.size.heightDp / 2 + SLOT_GAP_DP)
        val dockWidthDp by rememberUpdatedState(centre.dockWidthDp)

        // 1. Centre slot. Normally the Moonlight stream; while watching it is a transparent control layer over the
        // video surface. The pill dock Orbiter always hangs off this panel.
        if (centerVisible) SpatialPanel(
            modifier = SubspaceModifier
                .width(centre.size.widthDp.dp)
                .height(centre.size.heightDp.dp)
                .offset(0.dp, 0.dp, 0.dp)
                .movable()
                .resizableCentre(centre),
        ) {
            val panelColor = if (mode == MediaSlotMode.WATCHING) Color.Transparent else HelixPanel
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = panelColor,
                shape = RoundedCornerShape(if (isActivelyStreaming && mode != MediaSlotMode.WATCHING) 0.dp else PanelCorner),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    if (slotLayout.centerHostContent) {
                        mediaHost.Content(slotState(MediaPlacement.CENTER), Modifier.fillMaxSize())
                    } else {
                        // Chrome-free: just the video well or its launch screen. Status and controls are in the dock.
                        CenterPanel(
                            streamViewModel = streamViewModel,
                            dashboardViewModel = dashboardViewModel,
                            modifier = Modifier.fillMaxSize(),
                            monitoringViewModel = monitoringViewModel,
                        )
                    }

                    // The ONE dock (top-centre Orbiter; no bottom orbiter to avoid Android XR system bar collisions).
                    Orbiter(
                        position = OrbiterPosition.TopCenter(),
                        shape = OrbiterDefaults.Shape,
                    ) {
                      Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CockpitDock(
                            // An Orbiter is no wider than its panel. While that moves, the dock keeps to one width.
                            modifier = Modifier.widthIn(max = dockWidthDp.dp).padding(6.dp),
                            streamControls = if (streamingNow) controlsSlot else null,
                            overflow = { OverflowMenuButton(overflowEntries, onOverflow) },
                            terminalSelected = leftVisible,
                            onToggleTerminal = { spatialViewModel.togglePanel(SpatialPanelId.LEFT_TERMINAL) },
                            workspaceSelected = currentRightItems.isSelected(RightWing.WORKSPACE),
                            onToggleWorkspace = { currentRightItems.press(RightWing.WORKSPACE) },
                            houseSelected = currentRightItems.isSelected(RightWing.HOUSE),
                            onToggleHouse = if (houseEnabled) {
                                { currentRightItems.press(RightWing.HOUSE) }
                            } else null,
                            mediaSelected = mediaVisible || mode == MediaSlotMode.WATCHING,
                            onToggleMedia = if (mediaAvailable) {
                                { spatialViewModel.togglePanel(SpatialPanelId.FLOATING_MEDIA) }
                            } else null,
                            alertCount = alertSummary.first,
                            hasCriticalAlerts = alertSummary.second,
                            alertsSelected = currentRightItems.alertsSelected,
                            onOpenAlerts = {
                                currentRightItems.pressAlerts()
                                workspaceViewModel.pages.leave()
                            },
                            streamChipContent = { LiveStreamStatusChip(streamViewModel.uiState, network) },
                            onToggleSpace = { currentOnRequestHomeSpace() },
                            inFullSpace = true,
                        )
                        errorMessage?.let {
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
                .width(WING_WIDTH_DP.dp)
                .height(WING_HEIGHT_DP.dp)
                .offset((-wingOffsetXDp).dp, 0.dp, 80.dp)
                .rotate(0f, WING_YAW_DEGREES, 0f)
                .movable()
                .resizable(),
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = HelixPanel,
                shape = RoundedCornerShape(PanelCorner),
                border = HelixEdge.Panel,
            ) {
                TerminalPanel(
                    terminalViewModel = terminalViewModel,
                    dashboardViewModel = dashboardViewModel,
                    nav = currentNav,
                    onNavChange = currentOnNavChange,
                    monitoringViewModel = monitoringViewModel,
                )
            }
        }

        // 3. Right Wing SpatialPanel: Workspace (hosts, needs attention, stacks) or House, whichever is in front
        if (rightItems.wingVisible) SpatialPanel(
            modifier = SubspaceModifier
                .width(WING_WIDTH_DP.dp)
                .height(WING_HEIGHT_DP.dp)
                .offset(wingOffsetXDp.dp, 0.dp, 80.dp)
                .rotate(0f, -WING_YAW_DEGREES, 0f)
                .movable()
                .resizable(),
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = HelixPanel,
                shape = RoundedCornerShape(PanelCorner),
                border = HelixEdge.Panel,
            ) {
                if (currentNav.rightWing == RightWing.HOUSE) HousePanel() else RightWingPanel(
                    nav = currentNav,
                    onNavChange = currentOnNavChange,
                    dashboardViewModel = dashboardViewModel,
                    workspaceViewModel = workspaceViewModel,
                    monitoringViewModel = monitoringViewModel,
                    links = WorkspaceLinks(
                        openConsole = { hostId, hostName, containerId, containerName ->
                            terminalViewModel.openDockerConsoleTab(hostId, hostName, containerId, containerName)
                            spatialViewModel.togglePanel(SpatialPanelId.LEFT_TERMINAL, true)
                            currentOnNavChange(currentNav.showTerminal())
                        },
                        openTerminal = { host ->
                            if (host.enableTerminal) {
                                terminalViewModel.openHostSshTab(host)
                                spatialViewModel.togglePanel(SpatialPanelId.LEFT_TERMINAL, true)
                                currentOnNavChange(currentNav.showTerminal())
                            }
                        },
                        // The stream panel is beside this one, so picking the PC is enough.
                        stream = if (streamUnderWay) {
                            null
                        } else {
                            { host ->
                                spatialViewModel.togglePanel(SpatialPanelId.CENTER_DESKTOP, true)
                                streamViewModel.selectHost(host)
                            }
                        },
                    ),
                )
            }
        }

        // 5. Unified media slot.
        //   A (music): the list of sources with Spotify beside it, in a small panel under the centre slot.
        //   C (video): a video plays in the same panel, a little higher.
        //   B (watching): the video takes the centre slot. The small panel keeps the list and Spotify, or takes the
        //   Moonlight stream while one runs.
        // One panel for both heights, so that a video that starts does not build its page anew.
        // A host that draws its own video (an embedded client) gets a video-height panel instead of Helix's surface.
        val slotHeightDp = if (slotLayout.compact == CompactSlotKind.CONTENT_WITH_VIDEO) {
            VIDEO_MINI_PANEL_HEIGHT_DP
        } else {
            MUSIC_SLOT_HEIGHT_DP
        }
        if (slotLayout.compact != CompactSlotKind.NONE) SpatialPanel(
            modifier = SubspaceModifier
                .width(SLOT_WIDTH_DP.dp)
                .height(slotHeightDp.dp)
                .offset(0.dp, (slotTopDp - slotHeightDp / 2).dp, 10.dp)
                .movable()
                .resizable(),
        ) {
            Surface(
                color = HelixPanel,
                shape = RoundedCornerShape(PanelCorner),
                border = HelixEdge.Panel,
                modifier = Modifier.fillMaxSize(),
            ) {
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
            Surface(
                color = HelixPanel,
                shape = RoundedCornerShape(PanelCorner),
                border = HelixEdge.Panel,
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    CenterPanel(
                        streamViewModel = streamViewModel,
                        dashboardViewModel = dashboardViewModel,
                        modifier = Modifier.fillMaxSize(),
                        monitoringViewModel = monitoringViewModel,
                    )
                    Button(
                        onClick = { watching = false },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = HelixAction,
                            contentColor = HelixOnAction,
                        ),
                        shape = RoundedCornerShape(PanelCorner),
                        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).height(DockTouchTarget),
                    ) {
                        Icon(HelixIcons.Swap, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text("Swap back", fontSize = 14.sp, modifier = Modifier.padding(start = 6.dp))
                    }
                }
            }
        }

        if (showSession) SpatialPanel(
            modifier = SubspaceModifier
                .width(SESSION_WIDTH_DP.dp)
                .height(580.dp)
                .offset(0.dp, 0.dp, 180.dp)
                .movable()
                .resizable(),
        ) {
            Surface(
                color = MaterialTheme.colorScheme.background,
                shape = RoundedCornerShape(PanelCorner),
                border = HelixEdge.Panel,
                modifier = Modifier.fillMaxSize(),
            ) {
                SessionPanel(
                    dashboardViewModel = dashboardViewModel,
                    onClose = { currentOnShowSession(false) },
                )
            }
        }
    }
}

/**
 * Resizing by hand for the centre panel. The size goes through [centre] and not through the library's own policy: that
 * one keeps the size of the hand and ignores width() and height() from then on, so a stream could not make the panel
 * grow. There is no handle while the panel moves, which also ends a drag that a stream start or end interrupts.
 */
@Composable
private fun SubspaceModifier.resizableCentre(centre: CentrePanelState): SubspaceModifier {
    val density = LocalDensity.current
    return resizable(
        enabled = !centre.moving,
        minimumSize = DpVolumeSize(CENTRE_MIN_WIDTH_DP.dp, CENTRE_MIN_HEIGHT_DP.dp, 0.dp),
        resizePolicy = ResizePolicy.custom { event ->
            if (event.type == SpatialResizeEventType.End) {
                val size = with(density) { DpSize(event.size.width.toDp(), event.size.height.toDp()) }
                centre.onResized(CentreSize(size.width.value.roundToInt(), size.height.value.roundToInt()))
            }
        },
    )
}
