package com.onyxlens.helix.ui.spatial

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import androidx.xr.compose.platform.LocalSpatialCapabilities
import androidx.xr.compose.spatial.Orbiter
import androidx.xr.compose.spatial.OrbiterDefaults
import androidx.xr.compose.spatial.OrbiterPosition
import androidx.xr.compose.spatial.Subspace
import androidx.xr.compose.subspace.SpatialPanel
import androidx.xr.compose.subspace.layout.ResizePolicy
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
import com.onyxlens.helix.ui.cockpit.MediaSlotMode
import com.onyxlens.helix.ui.cockpit.CompactSlotKind
import com.onyxlens.helix.ui.cockpit.EmbeddedMediaState
import com.onyxlens.helix.ui.cockpit.LocalEmbeddedMediaHost
import com.onyxlens.helix.ui.cockpit.MediaPlacement
import com.onyxlens.helix.ui.cockpit.mediaSlotLayout
import com.onyxlens.helix.ui.cockpit.PanelCorner
import com.onyxlens.helix.ui.cockpit.LiveStreamStatusChip
import com.onyxlens.helix.ui.cockpit.mediaAfterPress
import com.onyxlens.helix.ui.cockpit.mediaCanResize
import com.onyxlens.helix.ui.cockpit.mediaSlotMode
import com.onyxlens.helix.ui.cockpit.sidePanelVisible
import com.onyxlens.helix.ui.cockpit.videoInCentre
import com.onyxlens.helix.ui.house.HousePanel
import com.onyxlens.helix.ui.house.LocalHouseEnabled
import com.onyxlens.helix.ui.panels.CenterPanel
import com.onyxlens.helix.ui.panels.ErrorBanner
import com.onyxlens.helix.ui.panels.MediaArea
import com.onyxlens.helix.ui.panels.NetworkLocation
import com.onyxlens.helix.ui.panels.NetworkLocationClassifier
import com.onyxlens.helix.ui.panels.OverflowAction
import com.onyxlens.helix.ui.panels.OverflowEntry
import com.onyxlens.helix.ui.panels.OverflowMenuButton
import com.onyxlens.helix.ui.panels.PanelNavState
import com.onyxlens.helix.ui.panels.SlotEdgePanel
import com.onyxlens.helix.ui.panels.SlotMediaPanel
import com.onyxlens.helix.ui.panels.WingHeader
import com.onyxlens.helix.ui.panels.WingSlot
import com.onyxlens.helix.ui.panels.leftWingChoice
import com.onyxlens.helix.ui.panels.leftWingChoices
import com.onyxlens.helix.ui.panels.mediaInWing
import com.onyxlens.helix.ui.panels.overflowMenuEntries
import com.onyxlens.helix.ui.panels.RightWing
import com.onyxlens.helix.ui.panels.RightWingPanel
import com.onyxlens.helix.ui.panels.rightWingChoice
import com.onyxlens.helix.ui.panels.rightWingChoices
import com.onyxlens.helix.ui.panels.TerminalPanel
import com.onyxlens.helix.ui.panels.rememberNetworkLocation
import com.onyxlens.helix.ui.parts.PageOver
import com.onyxlens.helix.ui.settings.CanOpenSettings
import com.onyxlens.helix.ui.settings.SettingsPanel
import com.onyxlens.helix.ui.settings.SettingsSection
import com.onyxlens.helix.ui.settings.SettingsState
import com.onyxlens.helix.ui.settings.settingsShowsProblemInline
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.DesktopViewModel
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
import com.onyxlens.helix.ui.theme.HelixEdge
import com.onyxlens.helix.ui.theme.HelixPanel
import com.onyxlens.helix.ui.workspace.WorkspaceLinks

/** Small media slot below the centre panel: music card or mini video. */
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
    settings: SettingsState,
    onDetachWindow: (String) -> Unit,
    onRequestFullSpace: () -> Unit = { spatialViewModel.setFullSpace() },
    onRequestHomeSpace: () -> Unit = { spatialViewModel.setHomeSpace() },
    monitoringViewModel: MonitoringViewModel? = null,
    modifier: Modifier = Modifier,
    desktopViewModel: DesktopViewModel? = null,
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

    // State B ("Watching") is entered with Enlarge, when a stream runs and the video starts by itself, and left with
    // Shrink, with the video page, or when a stream starts under an enlarged video.
    var watching by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(streamUnderWay) { if (streamUnderWay) watching = false }
    // A video and a Moonlight stream run together: the video never takes the centre by itself.
    val videoSwap = false
    val pageOpen = mediaHost.pageOpen
    LaunchedEffect(pageOpen) { if (!pageOpen) watching = false }
    // The video stops with the screen it is on, also when Full Space is left.
    DisposableEffect(mediaHost) { onDispose { mediaHost.pauseVideo() } }
    // At once, not after the effect above: a frame without the small panel would end the video that moves into it.
    val enlarged = videoInCentre(watching, videoSwap)
    val mode = mediaSlotMode(hasVideo = hasVideo, watching = enlarged)

    val streamSized by streamViewModel.uiState.collectSliceWithLifecycle { needsStreamSize(it.streamState) }

    // Panels missing from the map are treated as visible. Terminal and Workspace stay as the user left them.
    val centerVisible = spatialUiState.panels[SpatialPanelId.CENTER_DESKTOP]?.visible != false
    val leftRequested = spatialUiState.panels[SpatialPanelId.LEFT_TERMINAL]?.visible != false
    val rightRequested = spatialUiState.panels[SpatialPanelId.RIGHT_WORKSPACE]?.visible != false
    val leftVisible = sidePanelVisible(leftRequested)
    // Media is off by default: missing from the map means hidden. A wing that holds Media owns the one host.
    val mediaInWing = nav.mediaInWing
    val mediaVisible = spatialUiState.panels[SpatialPanelId.FLOATING_MEDIA]?.visible == true && !mediaInWing
    val mediaAvailable = mediaHost.isAvailable()
    val slotLayout = mediaSlotLayout(
        mode = mode,
        mediaVisible = mediaVisible,
        available = mediaAvailable,
        hostProvidesOwnSurface = mediaHost.providesOwnVideoSurface,
    )
    LaunchedEffect(mediaVisible, mediaInWing) {
        if (mediaInWing) {
            // A wing panel owns the media host; the floating centre takeover must stay off.
            watching = false
        } else if (!mediaVisible) {
            watching = false
            mediaHost.pauseVideo()
        }
    }

    // Keep Orbiter subcomposition reading fresh nav state & callbacks (Orbiter lambdas can capture stale closures).
    val currentNav by rememberUpdatedState(nav)
    val currentOnNavChange by rememberUpdatedState(onNavChange)
    val rightItems = RightWingItems({ currentNav }, rightRequested, settings) { next, wingVisible ->
        spatialViewModel.togglePanel(SpatialPanelId.RIGHT_WORKSPACE, wingVisible)
        currentOnNavChange(next)
    }
    val currentRightItems by rememberUpdatedState(rightItems)
    val currentOnRequestHomeSpace by rememberUpdatedState(onRequestHomeSpace)
    val slotState = { placement: MediaPlacement ->
        EmbeddedMediaState(
            placement = placement,
            hasVideo = hasVideo,
            canPlayVideo = true,
            pageInCentre = placement == MediaPlacement.COMPACT && enlarged,
            // The stream and the media panel run side by side: the compact slot offers no takeover while one runs.
            canResize = mediaCanResize(placement, videoSwap) &&
                !(streamUnderWay && placement == MediaPlacement.COMPACT),
            onOpenSettings = { settings.open(SettingsSection.MEDIA) },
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
    val overflowEntries = overflowMenuEntries(canDetach = false, hasTrackpad = false)
    val onOverflow: (OverflowEntry) -> Unit = { entry ->
        when (entry.action) {
            OverflowAction.SETTINGS -> settings.open()
            OverflowAction.REFRESH -> {
                dashboardViewModel.refreshHomelabData()
                workspaceViewModel.refresh()
            }
            OverflowAction.SIGN_OUT -> settings.askToSignOut(dashboardViewModel::signOut)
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
                        CanOpenSettings(settings::open) {
                            CenterPanel(
                                streamViewModel = streamViewModel,
                                dashboardViewModel = dashboardViewModel,
                                modifier = Modifier.fillMaxSize(),
                                monitoringViewModel = monitoringViewModel,
                                desktopViewModel = desktopViewModel,
                            )
                        }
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
                            mediaSelected = mediaVisible || mode == MediaSlotMode.WATCHING || currentNav.mediaInWing,
                            onToggleMedia = if (mediaAvailable) {
                                {
                                    val current = currentNav
                                    if (current.mediaInWing) {
                                        watching = false
                                        currentOnNavChange(
                                            if (current.leftSlot == WingSlot.MEDIA) {
                                                current.selectLeftSlot(WingSlot.DEFAULT)
                                            } else {
                                                current.selectRightSlot(WingSlot.DEFAULT)
                                            },
                                        )
                                    } else {
                                        val media = spatialViewModel.uiState.value.panels[SpatialPanelId.FLOATING_MEDIA]
                                        val open = mediaAfterPress(media?.visible == true, watching)
                                        watching = false
                                        spatialViewModel.togglePanel(SpatialPanelId.FLOATING_MEDIA, open)
                                    }
                                }
                            } else null,
                            alertCount = alertSummary.first,
                            hasCriticalAlerts = alertSummary.second,
                            alertsSelected = currentRightItems.alertsSelected,
                            onOpenAlerts = { currentRightItems.pressAlerts(workspaceViewModel.pages::leave) },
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
                Column(modifier = Modifier.fillMaxSize()) {
                    WingHeader(
                        choices = leftWingChoices(),
                        selected = currentNav.leftWingChoice(),
                        onSelect = { choice -> currentOnNavChange(currentNav.selectLeftSlot(choice.slot)) },
                    )
                    val contentModifier = Modifier.weight(1f)
                    when (currentNav.leftSlot) {
                        WingSlot.MEDIA -> SlotMediaPanel(
                            host = mediaHost,
                            onOpenSettings = { settings.open(SettingsSection.MEDIA) },
                            modifier = contentModifier,
                        )
                        WingSlot.EDGE -> SlotEdgePanel(
                            dashboardViewModel = dashboardViewModel,
                            desktopViewModel = desktopViewModel,
                            modifier = contentModifier,
                        )
                        WingSlot.DEFAULT -> TerminalPanel(
                            terminalViewModel = terminalViewModel,
                            dashboardViewModel = dashboardViewModel,
                            nav = currentNav,
                            onNavChange = currentOnNavChange,
                            monitoringViewModel = monitoringViewModel,
                            modifier = contentModifier,
                        )
                    }
                }
            }
        }

        // 3. Right Wing SpatialPanel: Workspace (hosts, needs attention, stacks) or House, or Settings over it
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
                PageOver(
                    page = if (settings.isOpen) settings else null,
                    sameWhen = { it },
                    pageContent = {
                        SettingsPanel(
                            dashboardViewModel,
                            streamViewModel,
                            it,
                            showProblem = settingsShowsProblemInline(centerVisible),
                        )
                    },
                ) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        WingHeader(
                            choices = rightWingChoices(houseEnabled),
                            selected = currentNav.rightWingChoice(houseEnabled),
                            onSelect = { choice ->
                                currentOnNavChange(currentNav.selectRightSlot(choice.slot, house = choice.house))
                            },
                        )
                        val contentModifier = Modifier.weight(1f)
                        when (currentNav.rightSlot) {
                            WingSlot.MEDIA -> SlotMediaPanel(
                                host = mediaHost,
                                onOpenSettings = { settings.open(SettingsSection.MEDIA) },
                                modifier = contentModifier,
                            )
                            WingSlot.EDGE -> SlotEdgePanel(
                                dashboardViewModel = dashboardViewModel,
                                desktopViewModel = desktopViewModel,
                                modifier = contentModifier,
                            )
                            WingSlot.DEFAULT -> if (currentNav.rightWing == RightWing.HOUSE) {
                                HousePanel(contentModifier)
                            } else {
                                RightWingPanel(
                                    nav = currentNav,
                                    onNavChange = currentOnNavChange,
                                    dashboardViewModel = dashboardViewModel,
                                    workspaceViewModel = workspaceViewModel,
                                    monitoringViewModel = monitoringViewModel,
                                    links = WorkspaceLinks(
                                        openConsole = { hostId, hostName, containerId, containerName ->
                                            terminalViewModel.openDockerConsoleTab(
                                                hostId,
                                                hostName,
                                                containerId,
                                                containerName,
                                            )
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
                                                desktopViewModel?.deactivate()
                                                spatialViewModel.togglePanel(SpatialPanelId.CENTER_DESKTOP, true)
                                                streamViewModel.selectHost(host)
                                            }
                                        },
                                        openDesktop = desktopViewModel?.let { vm ->
                                            { host ->
                                                vm.open(host)
                                                spatialViewModel.togglePanel(
                                                    SpatialPanelId.CENTER_DESKTOP,
                                                    true,
                                                )
                                            }
                                        },
                                    ),
                                    modifier = contentModifier,
                                )
                            }
                        }
                    }
                }
            }
        }

        // 5. Unified media slot.
        //   A (music): the list of sources with Spotify beside it, in a small panel under the centre slot.
        //   C (video): a video plays in the same panel, a little higher.
        //   B (watching): the video takes the centre slot. The small panel keeps the list and
        //   Spotify.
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
                MediaArea(mediaHost, slotState(MediaPlacement.COMPACT), Modifier.fillMaxSize())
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
        resizePolicy = ResizePolicy.custom { event -> centre.onHandle(event.type, event.size, density) },
    )
}
