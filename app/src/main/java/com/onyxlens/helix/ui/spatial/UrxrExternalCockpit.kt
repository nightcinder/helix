package com.onyxlens.helix.ui.spatial

import android.app.Presentation
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.WindowManager
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.setViewTreeOnBackPressedDispatcherOwner
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.onyxlens.helix.house.HouseViewModel
import com.onyxlens.helix.tailnet.TailnetStatus
import com.onyxlens.helix.ui.layout.CockpitLayoutManager
import com.onyxlens.helix.ui.layout.LocalCockpitLayoutManager
import com.onyxlens.helix.ui.house.HousePanel
import com.onyxlens.helix.ui.house.LocalHouse
import com.onyxlens.helix.ui.house.LocalHouseEnabled
import com.onyxlens.helix.ui.panels.CenterPanel
import com.onyxlens.helix.ui.panels.LocalNetworkLocation
import com.onyxlens.helix.ui.panels.MediaArea
import com.onyxlens.helix.ui.panels.NetworkLocation
import com.onyxlens.helix.ui.panels.OverflowAction
import com.onyxlens.helix.ui.panels.OverflowMenuButton
import com.onyxlens.helix.ui.panels.PanelNavState
import com.onyxlens.helix.ui.panels.RightTab
import com.onyxlens.helix.ui.panels.RightWing
import com.onyxlens.helix.ui.panels.RightWingPanel
import com.onyxlens.helix.ui.panels.SlotEdgePanel
import com.onyxlens.helix.ui.panels.SlotMediaPanel
import com.onyxlens.helix.ui.panels.TerminalPanel
import com.onyxlens.helix.ui.panels.WingChoice
import com.onyxlens.helix.ui.panels.WingHeader
import com.onyxlens.helix.ui.panels.WingSlot
import com.onyxlens.helix.ui.panels.leftWingChoice
import com.onyxlens.helix.ui.panels.leftWingChoices
import com.onyxlens.helix.ui.panels.mediaPlacementState
import com.onyxlens.helix.ui.panels.openDesktopInCentre
import com.onyxlens.helix.ui.panels.rightWingChoice
import com.onyxlens.helix.ui.panels.rightWingChoices
import com.onyxlens.helix.ui.panels.overflowMenuEntries
import com.onyxlens.helix.ui.parts.HelixMenuHost
import com.onyxlens.helix.ui.settings.CanOpenSettings
import com.onyxlens.helix.ui.settings.ForgetAtSignOut
import com.onyxlens.helix.ui.settings.LocalWindowSettings
import com.onyxlens.helix.ui.settings.SettingsPanel
import com.onyxlens.helix.ui.settings.SettingsSection
import com.onyxlens.helix.ui.settings.SettingsState
import com.onyxlens.helix.ui.settings.rememberSettingsState
import com.onyxlens.helix.ui.tailnet.LocalTailnetStatus
import com.onyxlens.helix.ui.state.TrackRecomposition
import com.onyxlens.helix.ui.state.collectSlice
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.onyxlens.helix.R
import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.spatial.DisplayModeCandidate
import com.onyxlens.helix.spatial.UrxrPresentationManager
import com.onyxlens.helix.spatial.preferredWindowFrameRate
import com.onyxlens.helix.spotify.SpotifyViewModel
import com.onyxlens.helix.ui.cockpit.CockpitDock
import com.onyxlens.helix.ui.cockpit.DockTouchTarget
import com.onyxlens.helix.ui.cockpit.EmbeddedMediaHost
import com.onyxlens.helix.ui.cockpit.EmbeddedMediaState
import com.onyxlens.helix.ui.cockpit.LocalEmbeddedMediaHost
import com.onyxlens.helix.ui.cockpit.LiveStreamStatusChip
import com.onyxlens.helix.ui.cockpit.MediaChooserHost
import com.onyxlens.helix.ui.cockpit.MediaPlacement
import com.onyxlens.helix.ui.cockpit.mediaCanResize
import com.onyxlens.helix.ui.cockpit.PanelCorner
import com.onyxlens.helix.ui.spotify.LocalSpotifyViewModel
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.DesktopViewModel
import com.onyxlens.helix.ui.state.MonitoringViewModel
import com.onyxlens.helix.ui.state.SpatialViewModel
import com.onyxlens.helix.ui.state.StreamUiState
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalUiState
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.WorkspaceUiState
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.stream.StreamControls
import com.onyxlens.helix.ui.stream.isInAppStreaming
import com.onyxlens.helix.ui.stream.isStreamUnderWay
import com.onyxlens.helix.ui.stream.settingsInUse
import com.onyxlens.helix.ui.stream.streamControlsVisibility
import com.onyxlens.helix.ui.theme.CornerMedium
import com.onyxlens.helix.ui.theme.CornerXLarge
import com.onyxlens.helix.ui.theme.HelixAction
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonSize
import com.onyxlens.helix.ui.theme.HelixButtonVariant
import com.onyxlens.helix.ui.theme.HelixControl
import com.onyxlens.helix.ui.theme.HelixDivider
import com.onyxlens.helix.ui.theme.HelixEdge
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixItemColors
import com.onyxlens.helix.ui.theme.HelixMotion
import com.onyxlens.helix.ui.theme.HelixOnAction
import com.onyxlens.helix.ui.theme.HelixPanel
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import com.onyxlens.helix.ui.theme.HelixTheme
import com.onyxlens.helix.ui.theme.HelixTile
import com.onyxlens.helix.ui.theme.helixItem
import com.onyxlens.helix.ui.theme.helixItemColors
import com.onyxlens.helix.ui.theme.pressScale
import com.onyxlens.helix.ui.theme.rememberReducedMotion
import com.onyxlens.helix.ui.workspace.WorkspaceLinks
import kotlinx.coroutines.flow.StateFlow

enum class UrxrCenterSlot {
    MOONLIGHT,
    MEDIA,
}

enum class UrxrRightSlot {
    NONE,
    WORKSPACE,
    HOUSE,
    MEDIA_COMPACT,
    MOONLIGHT_COMPACT,
    SETTINGS,
}

@Immutable
data class UrxrCockpitLayout(
    val showLeftTerminal: Boolean,
    val center: UrxrCenterSlot,
    val right: UrxrRightSlot,
)

/** True while the right column belongs to the wing slot (Workspace or House); media layouts win over it. */
fun urxrRightWingSlotVisible(layout: UrxrCockpitLayout): Boolean =
    layout.right == UrxrRightSlot.WORKSPACE || layout.right == UrxrRightSlot.HOUSE

/**
 * Pure column placement rules for `UrxrExternalCockpit` (`docs/media-native-design.md` §2.1 & Step 12):
 * - Workspace and House share the right column (`weight 1.1`); the one asked for last is in it.
 * - Compact Media replaces either of them.
 * - Expanded Media or active video takes the centre column (`weight 1.8`) and moves Moonlight to the right column,
 *   except while a stream is under way: the stream keeps the centre and Media stays compact beside it.
 *   With [railBesideVideo] (a video page in the centre and no stream) the Media list takes the right column instead.
 * - Terminal steps aside while active video occupies the centre column.
 * - Settings take the right column from whatever is in it, and give it back when they close.
 */
fun urxrCockpitLayout(
    terminalRequested: Boolean,
    workspaceRequested: Boolean,
    mediaOpen: Boolean,
    mediaExpanded: Boolean,
    hasVideo: Boolean,
    settingsOpen: Boolean = false,
    houseRequested: Boolean = false,
    railBesideVideo: Boolean = false,
    streamUnderWay: Boolean = false,
): UrxrCockpitLayout {
    if (mediaOpen && (mediaExpanded || hasVideo)) {
        return mediaCockpitLayout(
            terminalRequested = terminalRequested,
            hasVideo = hasVideo,
            settingsOpen = settingsOpen,
            railBesideVideo = railBesideVideo,
            streamUnderWay = streamUnderWay,
        )
    }
    val right = when {
        settingsOpen -> UrxrRightSlot.SETTINGS
        mediaOpen -> UrxrRightSlot.MEDIA_COMPACT
        houseRequested -> UrxrRightSlot.HOUSE
        workspaceRequested -> UrxrRightSlot.WORKSPACE
        else -> UrxrRightSlot.NONE
    }
    return UrxrCockpitLayout(
        showLeftTerminal = terminalRequested,
        center = UrxrCenterSlot.MOONLIGHT,
        right = right,
    )
}

private fun mediaCockpitLayout(
    terminalRequested: Boolean,
    hasVideo: Boolean,
    settingsOpen: Boolean,
    railBesideVideo: Boolean,
    streamUnderWay: Boolean,
): UrxrCockpitLayout {
    if (streamUnderWay) {
        // A stream and a video run together: Moonlight keeps the centre and the media panel stays beside it.
        return UrxrCockpitLayout(
            showLeftTerminal = terminalRequested,
            center = UrxrCenterSlot.MOONLIGHT,
            right = if (settingsOpen) UrxrRightSlot.SETTINGS else UrxrRightSlot.MEDIA_COMPACT,
        )
    }
    val right = when {
        settingsOpen -> UrxrRightSlot.SETTINGS
        railBesideVideo -> UrxrRightSlot.MEDIA_COMPACT
        else -> UrxrRightSlot.MOONLIGHT_COMPACT
    }
    return UrxrCockpitLayout(
        showLeftTerminal = terminalRequested && !hasVideo,
        center = UrxrCenterSlot.MEDIA,
        right = right,
    )
}

/**
 * URXR 3DoF External Presentation Cockpit.
 * Renders the 3-column ultrawide glasses layout (Terminal | Moonlight or Media | Workspace or Media)
 * on connected URXR glasses or an external presentation display (3840x1200 or 1920x1200), paired with
 * [UrxrCursorController] for single-cursor position routing, the 1-second rest gesture cheat sheet,
 * and the on-glasses keyboard.
 */
@Composable
fun UrxrExternalCockpit(
    streamViewModel: StreamViewModel,
    terminalViewModel: TerminalViewModel,
    workspaceViewModel: WorkspaceViewModel,
    dashboardViewModel: DashboardViewModel,
    modifier: Modifier = Modifier,
    monitoringViewModel: MonitoringViewModel? = null,
    showTerminal: Boolean = true,
    showWorkspace: Boolean = true,
    initialMediaOpen: Boolean = false,
    mediaHost: EmbeddedMediaHost = LocalEmbeddedMediaHost.current,
    cursorController: UrxrCursorController? = LocalUrxrCursorController.current,
    desktopViewModel: DesktopViewModel? = null,
) {
    TrackRecomposition("UrxrExternalCockpit")
    var terminalRequested by remember(showTerminal) { mutableStateOf(showTerminal) }
    var workspaceRequested by remember(showWorkspace) { mutableStateOf(showWorkspace) }
    val houseEnabled = LocalHouseEnabled.current
    var houseRequested by remember { mutableStateOf(false) }
    var mediaOpen by remember(initialMediaOpen) { mutableStateOf(initialMediaOpen) }
    var mediaExpanded by remember { mutableStateOf(false) }
    val settings = rememberSettingsState()
    // Only the tabs inside the two wings are used here: all columns show at once, so there is no area to pick.
    var nav by remember { mutableStateOf(PanelNavState()) }
    val showTerminalTab = {
        terminalRequested = true
        nav = nav.showTerminal()
    }

    val mediaAvailable = mediaHost.isAvailable()
    val hasVideo = mediaHost.hasVideo()
    val pageOpen = mediaHost.pageOpen
    val streamUnderWay by streamViewModel.uiState.collectSlice { isStreamUnderWay(it.streamState) }
    val wingMedia = nav.leftSlot == WingSlot.MEDIA || nav.rightSlot == WingSlot.MEDIA
    val layout = urxrCockpitLayout(
        terminalRequested = terminalRequested,
        workspaceRequested = workspaceRequested,
        mediaOpen = mediaOpen && mediaAvailable && !wingMedia,
        mediaExpanded = mediaExpanded,
        hasVideo = mediaExpanded && hasVideo,
        settingsOpen = settings.isOpen,
        houseRequested = houseRequested && houseEnabled,
        railBesideVideo = mediaExpanded && !streamUnderWay && pageOpen,
        streamUnderWay = streamUnderWay,
    )
    val mediaPlacement = mediaPlacementState(
        nav = nav,
        columnOpen = mediaOpen,
        available = mediaAvailable,
        enlarged = mediaExpanded,
        streamUnderWay = streamUnderWay,
        compactHidden = settings.isOpen,
        leftWingVisible = layout.showLeftTerminal,
        rightWingVisible = !settings.isOpen && urxrRightWingSlotVisible(layout),
    )
    // A video and a Moonlight stream run together: the video never takes the centre by itself.
    // Media pauses only when it leaves the screen; moving it into a wing keeps it playing and keeps its state.
    LaunchedEffect(mediaPlacement.surface) {
        if (mediaPlacement.pauseVideo) {
            mediaExpanded = false
            mediaHost.pauseVideo()
        }
    }
    // A stream that starts gets the centre, and a video page that is left gives it back.
    LaunchedEffect(streamUnderWay) { if (streamUnderWay) mediaExpanded = false }
    LaunchedEffect(pageOpen) { if (!pageOpen) mediaExpanded = false }
    // The video stops with the glasses' screen.
    DisposableEffect(mediaHost) { onDispose { mediaHost.pauseVideo() } }

    val currentMediaOpen by rememberUpdatedState(mediaOpen)
    val currentMediaExpanded by rememberUpdatedState(mediaExpanded)
    val currentWingOwnsMedia by rememberUpdatedState(mediaPlacement.wingOwnsMedia)
    val currentMediaHost by rememberUpdatedState(mediaHost)
    val backOwner = LocalOnBackPressedDispatcherOwner.current
    val currentBackDispatcher by rememberUpdatedState(backOwner?.onBackPressedDispatcher)
    DisposableEffect(cursorController) {
        cursorController?.setBackHandler {
            val dispatcher = currentBackDispatcher
            when {
                // An open menu or page lies on top of the columns, so it closes before any column does.
                dispatcher?.hasEnabledCallbacks() == true -> {
                    dispatcher.onBackPressed()
                    true
                }
                // A wing owns the host; Back must not consume the column state hidden behind it.
                currentWingOwnsMedia -> false
                currentMediaOpen && currentMediaExpanded -> {
                    mediaExpanded = false
                    true
                }
                currentMediaOpen && (currentMediaHost as? MediaChooserHost)?.choice != null -> {
                    (currentMediaHost as? MediaChooserHost)?.choice = null
                    true
                }
                currentMediaOpen -> {
                    mediaOpen = false
                    true
                }
                else -> false
            }
        }
        onDispose { cursorController?.setBackHandler(null) }
    }

    val streamSlice by streamViewModel.uiState.collectSlice {
        Triple(
            isInAppStreaming(it.streamState),
            streamControlsVisibility(it.streamState).any,
            it.streamState.settingsInUse(it.config).resolution,
        )
    }
    val isActivelyStreaming = streamSlice.first
    val streamingControlsVisible = streamSlice.second
    val streamSized by streamViewModel.uiState.collectSlice { needsStreamSize(it.streamState) }
    val resolution = streamSlice.third
    val alertSummary = monitoringViewModel?.uiState?.collectSlice {
        it.activeAlertCount to it.hasCriticalAlerts
    }?.value ?: (0 to false)
    val reducedMotion = rememberReducedMotion()

    // Null while no column shows the stream: what stands in its place gets the pointer and the keys then.
    var moonlightRawBounds by remember { mutableStateOf<UrxrRect?>(null) }
    val aspectRatio = resolution.aspectRatio
    val remoteWidth = resolution.width
    val remoteHeight = resolution.height

    LaunchedEffect(cursorController, moonlightRawBounds, isActivelyStreaming, aspectRatio, remoteWidth, remoteHeight) {
        val raw = moonlightRawBounds
        val fitted = if (raw != null) fitAspectRect(raw, aspectRatio) else null
        cursorController?.setMoonlightPanel(
            bounds = fitted,
            streamActive = isActivelyStreaming,
            remoteWidth = remoteWidth,
            remoteHeight = remoteHeight,
        )
    }

    val mediaSlotState = { placement: MediaPlacement ->
        EmbeddedMediaState(
            placement = placement,
            hasVideo = hasVideo,
            canPlayVideo = true,
            pageInCentre = placement == MediaPlacement.COMPACT && layout.center == UrxrCenterSlot.MEDIA,
            // While a stream runs the compact panel offers no takeover: both stay up side by side.
            canResize = mediaCanResize(placement, streamUnderWay),
            onOpenSettings = { settings.open(SettingsSection.MEDIA) },
            onToggleExpand = {
                if (placement == MediaPlacement.CENTER) {
                    mediaExpanded = false
                } else if (!streamUnderWay) {
                    mediaExpanded = true
                }
            },
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .onSizeChanged { size ->
                cursorController?.setViewportSize(size.width.toFloat(), size.height.toFloat())
            },
    ) {
        HelixMenuHost(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CockpitDock(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .onGloballyPositioned { coords ->
                        cursorController?.setDockBounds(coords.boundsInRoot().toUrxrRect())
                    },
                streamChipContent = { LiveStreamStatusChip(streamViewModel.uiState) },
                terminalSelected = layout.showLeftTerminal,
                onToggleTerminal = { terminalRequested = !terminalRequested },
                workspaceSelected = layout.right == UrxrRightSlot.WORKSPACE && nav.rightSlot == WingSlot.DEFAULT,
                onToggleWorkspace = {
                    // House, media, Edge or settings are in its column: the first press brings Workspace back.
                    val showingWorkspace = layout.right == UrxrRightSlot.WORKSPACE && nav.rightSlot == WingSlot.DEFAULT
                    settings.leave {
                        workspaceRequested = !showingWorkspace
                        houseRequested = false
                        mediaOpen = false
                        nav = nav.selectRightSlot(WingSlot.DEFAULT, house = false)
                    }
                },
                houseSelected = layout.right == UrxrRightSlot.HOUSE && nav.rightSlot == WingSlot.DEFAULT,
                onToggleHouse = if (houseEnabled) {
                    {
                        val showingHouse = layout.right == UrxrRightSlot.HOUSE && nav.rightSlot == WingSlot.DEFAULT
                        settings.leave {
                            houseRequested = !showingHouse
                            // Pressing the lit one empties the column, as with Workspace.
                            workspaceRequested = false
                            mediaOpen = false
                            nav = nav.selectRightSlot(WingSlot.DEFAULT, house = true)
                        }
                    }
                } else {
                    null
                },
                mediaSelected = mediaPlacement.onScreen,
                onToggleMedia = if (mediaAvailable) {
                    {
                        settings.leave {
                            val current = nav
                            when {
                                // A visible wing holding Media turns it off; House stays House.
                                mediaPlacement.inWing -> {
                                    nav = current.closeSlot(WingSlot.MEDIA)
                                    mediaOpen = false
                                }
                                // A hidden or covered wing still owns Media: open it visibly on this press.
                                mediaPlacement.wingOwnsMedia -> {
                                    nav = current.closeSlot(WingSlot.MEDIA)
                                    mediaOpen = true
                                }
                                // Media layouts win over a hidden Edge slot; Settings keeps its existing Edge swap.
                                current.rightSlot == WingSlot.EDGE &&
                                    (urxrRightWingSlotVisible(layout) || layout.right == UrxrRightSlot.SETTINGS) -> {
                                    nav = current.selectRightSlot(WingSlot.MEDIA)
                                    mediaOpen = false
                                }
                                else -> mediaOpen = !mediaPlacement.onScreen
                            }
                        }
                    }
                } else {
                    null
                },
                alertCount = alertSummary.first,
                hasCriticalAlerts = alertSummary.second,
                alertsSelected = layout.right == UrxrRightSlot.WORKSPACE &&
                    nav.rightSlot == WingSlot.DEFAULT &&
                    nav.rightTab == RightTab.ALERTS,
                onOpenAlerts = {
                    settings.leave {
                        nav = nav.showAlerts()
                        workspaceViewModel.pages.leave()
                        workspaceRequested = true
                        houseRequested = false
                        mediaOpen = false
                    }
                },
                overflow = {
                    UrxrOverflowMenu(dashboardViewModel, workspaceViewModel, settings, cursorController)
                },
                streamControls = if (streamingControlsVisible) {
                    { StreamControls(viewModel = streamViewModel, compact = false) }
                } else {
                    null
                },
            )

            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (layout.showLeftTerminal) {
                    DisposableEffect(cursorController) {
                        onDispose { cursorController?.setTerminalPanel(null) }
                    }
                    Surface(
                        modifier = Modifier
                            .weight(1.1f)
                            .fillMaxHeight()
                            .graphicsLayer()
                            .onGloballyPositioned { coords ->
                                val bounds = if (nav.leftSlot == WingSlot.DEFAULT) {
                                    coords.boundsInRoot().toUrxrRect()
                                } else {
                                    null
                                }
                                cursorController?.setTerminalPanel(bounds)
                            },
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(PanelCorner),
                        border = HelixEdge.Panel,
                    ) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            WingHeader(
                                choices = leftWingChoices(),
                                selected = nav.leftWingChoice(),
                                onSelect = { choice ->
                                    nav = nav.selectLeftSlot(choice.slot)
                                    // Media in the wing keeps the current video and its state; Edge leaves Media.
                                    if (choice.slot == WingSlot.EDGE) mediaOpen = false
                                },
                            )
                            val contentModifier = Modifier.weight(1f).fillMaxWidth()
                            when (nav.leftSlot) {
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
                                    monitoringViewModel = monitoringViewModel,
                                    nav = nav,
                                    onNavChange = { nav = it },
                                    modifier = contentModifier,
                                )
                            }
                        }
                    }
                }

                when (layout.center) {
                    UrxrCenterSlot.MOONLIGHT -> {
                        DisposableEffect(Unit) { onDispose { moonlightRawBounds = null } }
                        Surface(
                            // Only the picture needs the room. Until then Workspace shows list and detail together.
                            modifier = Modifier
                                .weight(urxrStreamColumnWeight(streamSized))
                                .fillMaxHeight()
                                .graphicsLayer()
                                .onGloballyPositioned { coords ->
                                    moonlightRawBounds = coords.boundsInRoot().toUrxrRect()
                                },
                            color = Color.Black,
                            shape = RoundedCornerShape(if (isActivelyStreaming) 0.dp else PanelCorner),
                            border = if (isActivelyStreaming) null else HelixEdge.Panel,
                        ) {
                            CanOpenSettings(settings::open) {
                                CenterPanel(
                                    streamViewModel = streamViewModel,
                                    dashboardViewModel = dashboardViewModel,
                                    monitoringViewModel = monitoringViewModel,
                                    desktopViewModel = desktopViewModel,
                                )
                            }
                        }
                    }

                    UrxrCenterSlot.MEDIA -> {
                        Surface(
                            modifier = Modifier
                                .weight(1.8f)
                                .fillMaxHeight(),
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(PanelCorner),
                            border = HelixEdge.Panel,
                        ) {
                            Column(modifier = Modifier.fillMaxSize()) {
                                // A video page has its own bar, and only one bar stands over a video.
                                if (!pageOpen) {
                                    UrxrPanelHeader(
                                        title = "Media",
                                        actionLabel = "Collapse",
                                        onAction = { mediaExpanded = false },
                                    )
                                }
                                mediaHost.Content(
                                    state = mediaSlotState(MediaPlacement.CENTER),
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth(),
                                )
                            }
                        }
                    }
                }

                val onSelectRightChoice: (WingChoice) -> Unit = { choice ->
                    val isDefault = choice.slot == WingSlot.DEFAULT
                    nav = nav.selectRightSlot(choice.slot, house = choice.house)
                    if (isDefault) {
                        workspaceRequested = !choice.house
                        houseRequested = choice.house && houseEnabled
                    }
                    // Media in the wing keeps the current video and its state; other choices leave Media.
                    if (choice.slot != WingSlot.MEDIA) mediaOpen = false
                }
                val rightHeader: @Composable () -> Unit = {
                    WingHeader(
                        choices = rightWingChoices(houseEnabled),
                        selected = nav.rightWingChoice(houseEnabled),
                        onSelect = onSelectRightChoice,
                    )
                }
                if (nav.rightSlot != WingSlot.DEFAULT && !settings.isOpen && urxrRightWingSlotVisible(layout)) {
                    UrxrSidePanel(Modifier.weight(1.1f).fillMaxHeight()) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            rightHeader()
                            val contentModifier = Modifier.weight(1f).fillMaxWidth()
                            when (nav.rightSlot) {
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
                                WingSlot.DEFAULT -> Unit
                            }
                        }
                    }
                } else when (layout.right) {
                    UrxrRightSlot.WORKSPACE -> {
                        UrxrSidePanel(Modifier.weight(1.1f).fillMaxHeight()) {
                            Column(modifier = Modifier.fillMaxSize()) {
                                rightHeader()
                                RightWingPanel(
                                    nav = nav,
                                    onNavChange = { nav = it },
                                    dashboardViewModel = dashboardViewModel,
                                    workspaceViewModel = workspaceViewModel,
                                    monitoringViewModel = monitoringViewModel,
                                    links = WorkspaceLinks(
                                        openConsole = { hostId, hostName, id, name ->
                                            terminalViewModel.openDockerConsoleTab(hostId, hostName, id, name)
                                            showTerminalTab()
                                        },
                                        openTerminal = { host ->
                                            if (host.enableTerminal) {
                                                terminalViewModel.openHostSshTab(host)
                                                showTerminalTab()
                                            }
                                        },
                                        // The stream is in the next column, so picking the PC is enough.
                                        stream = if (streamUnderWay) {
                                            null
                                        } else {
                                            { host ->
                                                desktopViewModel?.deactivate()
                                                streamViewModel.selectHost(host)
                                            }
                                        },
                                        openDesktop = desktopViewModel?.let { vm ->
                                            { host ->
                                                nav = openDesktopInCentre(nav, host, vm)
                                                mediaOpen = false
                                                mediaExpanded = false
                                            }
                                        },
                                    ),
                                    modifier = Modifier.weight(1f).fillMaxWidth(),
                                )
                            }
                        }
                    }

                    UrxrRightSlot.HOUSE -> {
                        UrxrSidePanel(Modifier.weight(1.1f).fillMaxHeight()) {
                            Column(modifier = Modifier.fillMaxSize()) {
                                rightHeader()
                                HousePanel(Modifier.weight(1f).fillMaxWidth())
                            }
                        }
                    }

                    UrxrRightSlot.SETTINGS -> {
                        UrxrSidePanel(Modifier.weight(1.1f).fillMaxHeight()) {
                            SettingsPanel(dashboardViewModel, streamViewModel, settings)
                        }
                    }

                    UrxrRightSlot.MEDIA_COMPACT -> {
                        Surface(
                            modifier = Modifier
                                .weight(1.1f)
                                .fillMaxHeight(),
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(PanelCorner),
                            border = HelixEdge.Panel,
                        ) {
                            Column(modifier = Modifier.fillMaxSize()) {
                                if (!pageOpen) {
                                    UrxrPanelHeader(
                                        title = "Media",
                                        actionLabel = if (streamUnderWay) null else "Expand",
                                        onAction = if (streamUnderWay) null else { { mediaExpanded = true } },
                                    )
                                }
                                MediaArea(
                                    host = mediaHost,
                                    state = mediaSlotState(MediaPlacement.COMPACT),
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth(),
                                )
                            }
                        }
                    }

                    UrxrRightSlot.MOONLIGHT_COMPACT -> {
                        DisposableEffect(Unit) { onDispose { moonlightRawBounds = null } }
                        Surface(
                            modifier = Modifier
                                .weight(1.1f)
                                .fillMaxHeight()
                                .graphicsLayer()
                                .onGloballyPositioned { coords ->
                                    moonlightRawBounds = coords.boundsInRoot().toUrxrRect()
                                },
                            color = Color.Black,
                            shape = RoundedCornerShape(PanelCorner),
                            border = HelixEdge.Panel,
                        ) {
                            Box(modifier = Modifier.fillMaxSize()) {
                                CanOpenSettings(settings::open) {
                                    CenterPanel(
                                        streamViewModel = streamViewModel,
                                        dashboardViewModel = dashboardViewModel,
                                        monitoringViewModel = monitoringViewModel,
                                        desktopViewModel = desktopViewModel,
                                    )
                                }
                                HelixButton(
                                    label = "Swap back",
                                    onClick = { mediaExpanded = false },
                                    variant = HelixButtonVariant.Primary,
                                    size = HelixButtonSize.Medium,
                                    icon = HelixIcons.Swap,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(12.dp),
                                )
                            }
                        }
                    }

                    UrxrRightSlot.NONE -> Unit
                }
            }
        }
        }

        // On-glasses keyboard, gesture cheat sheet, and hardware-layer cursor overlay live in their own
        // leaf scopes so 60-120 Hz cursor moves never recompose the 3-column cockpit behind them.
        if (cursorController != null) {
            UrxrCursorOverlays(
                cursorController = cursorController,
                reducedMotion = reducedMotion,
            )
        }
    }
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun UrxrSidePanel(modifier: Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(PanelCorner),
        border = HelixEdge.Panel,
        content = content,
    )
}

/** The same menu as in Panels, without the rows that only make sense in a window or on the phone. */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun UrxrOverflowMenu(
    dashboardViewModel: DashboardViewModel,
    workspaceViewModel: WorkspaceViewModel,
    settings: SettingsState,
    cursorController: UrxrCursorController?,
) {
    OverflowMenuButton(
        overflowMenuEntries(canDetach = false, hasTrackpad = false, hasTrackpadGuide = true),
    ) { entry ->
        when (entry.action) {
            OverflowAction.SETTINGS -> settings.open()
            OverflowAction.REFRESH -> {
                dashboardViewModel.refreshHomelabData()
                workspaceViewModel.refresh()
            }
            OverflowAction.TRACKPAD_GUIDE -> cursorController?.setCheatSheetVisible(true)
            OverflowAction.SIGN_OUT -> settings.askToSignOut(dashboardViewModel::signOut)
            OverflowAction.DETACH, OverflowAction.TRACKPAD -> Unit
        }
    }
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun androidx.compose.foundation.layout.BoxScope.UrxrCursorOverlays(
    cursorController: UrxrCursorController,
    reducedMotion: Boolean,
) {
    val overlayState by cursorController.state.collectSlice {
        Triple(it.keyboardVisible, it.keyboardTarget, it.cheatSheetVisible)
    }
    val enterDuration = if (reducedMotion) HelixMotion.FAST_MS else HelixMotion.STANDARD_MS
    val exitDuration = HelixMotion.EXIT_MS

    AnimatedVisibility(
        visible = overlayState.first,
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(16.dp),
        enter = fadeIn(tween(enterDuration, easing = HelixMotion.StandardEasing)),
        exit = fadeOut(tween(exitDuration, easing = HelixMotion.ExitEasing)),
    ) {
        UrxrOnGlassesKeyboard(
            target = overlayState.second,
            onChar = cursorController::sendKeyboardChar,
            onBackspace = cursorController::sendKeyboardBackspace,
            onEnter = cursorController::sendKeyboardEnter,
            onEscape = cursorController::sendKeyboardEscape,
            onClose = { cursorController.setKeyboardVisible(false) },
        )
    }

    AnimatedVisibility(
        visible = overlayState.third,
        modifier = Modifier.align(Alignment.Center),
        enter = fadeIn(tween(enterDuration, easing = HelixMotion.StandardEasing)),
        exit = fadeOut(tween(exitDuration, easing = HelixMotion.ExitEasing)),
    ) {
        UrxrGestureCheatSheet()
    }

    UrxrCursorOverlay(cursorStateFlow = cursorController.state)
}

@Composable
private fun UrxrPanelHeader(
    title: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall.copy(
                fontSize = 16.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.Medium,
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (actionLabel != null && onAction != null) {
            HelixButton(
                label = actionLabel,
                onClick = onAction,
                variant = HelixButtonVariant.Tertiary,
                size = HelixButtonSize.Medium,
            )
        }
    }
}

/** The eight gesture pairs of the glasses trackpad guide, top to bottom (GlassGestures.png). */
internal val trackpadGuideRows: List<Pair<String, String>> = listOf(
    "One finger" to "Move the cursor",
    "Tap" to "Click",
    "Two fingers" to "Scroll",
    "Two-finger tap" to "Right-click",
    "Left edge" to "Back",
    "Right edge" to "Dock",
    "Bottom edge" to "Keyboard",
    "Hold volume down" to "Recenter",
)

private const val TRACKPAD_GUIDE_WIDTH_DP = 660f
private const val TRACKPAD_GUIDE_HEIGHT_DP = 680f
private val GuideWidth = TRACKPAD_GUIDE_WIDTH_DP.dp
private val GuideHeight = TRACKPAD_GUIDE_HEIGHT_DP.dp
private val GuidePadding = 24.dp
private val GuideTitleGap = 16.dp
private val GuideRowHeight = 64.dp

/** Scale that keeps the whole guide inside a short glasses display without changing its drawn proportions. */
internal fun trackpadGuideScale(maxWidthDp: Float, maxHeightDp: Float): Float {
    if (maxWidthDp <= 0f || maxHeightDp <= 0f) return 1f
    return minOf(1f, maxWidthDp / TRACKPAD_GUIDE_WIDTH_DP, maxHeightDp / TRACKPAD_GUIDE_HEIGHT_DP)
}

/** Trackpad guide shown on the glasses from the 1 s rest or the menu row. */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
internal fun UrxrGestureCheatSheet() {
    BoxWithConstraints(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        val scale = trackpadGuideScale(maxWidth.value, maxHeight.value)
        Surface(
            modifier = Modifier
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .requiredSize(width = GuideWidth, height = GuideHeight),
            color = HelixPanel,
            shape = RoundedCornerShape(CornerXLarge),
            border = HelixEdge.Panel,
        ) {
            Column(modifier = Modifier.fillMaxSize().padding(GuidePadding)) {
                Text(
                    text = "Trackpad",
                    style = MaterialTheme.typography.displaySmall,
                    color = HelixText,
                    modifier = Modifier.padding(bottom = GuideTitleGap),
                )
                trackpadGuideRows.forEach { (gesture, effect) ->
                    TrackpadGuideRow(gesture, effect)
                }
            }
        }
    }
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun TrackpadGuideRow(gesture: String, effect: String) {
    Box(modifier = Modifier.fillMaxWidth().height(GuideRowHeight)) {
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = gesture,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontSize = 20.sp,
                    lineHeight = 28.sp,
                    fontWeight = FontWeight.Normal,
                ),
                color = HelixTextSecondary,
            )
            Text(
                text = effect,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontSize = 20.sp,
                    lineHeight = 28.sp,
                    fontWeight = FontWeight.Medium,
                ),
                color = HelixText,
                textAlign = TextAlign.End,
            )
        }
        HorizontalDivider(
            modifier = Modifier.align(Alignment.TopStart),
            color = HelixDivider,
            thickness = 1.dp,
        )
    }
}

private val KEYBOARD_DIGITS = listOf('1', '2', '3', '4', '5', '6', '7', '8', '9', '0', '-', '=')
private val KEYBOARD_ROW_TOP = listOf('q', 'w', 'e', 'r', 't', 'y', 'u', 'i', 'o', 'p')
private val KEYBOARD_ROW_HOME = listOf('a', 's', 'd', 'f', 'g', 'h', 'j', 'k', 'l', '/')
private val KEYBOARD_ROW_BOTTOM = listOf('z', 'x', 'c', 'v', 'b', 'n', 'm', ',', '.')

@Composable
private fun UrxrOnGlassesKeyboard(
    target: UrxrKeyboardTarget,
    onChar: (Char) -> Unit,
    onBackspace: () -> Unit,
    onEnter: () -> Unit,
    onEscape: () -> Unit,
    onClose: () -> Unit,
) {
    var shifted by remember { mutableStateOf(false) }
    val targetLabel = when (target) {
        UrxrKeyboardTarget.HELIX_UI -> "Keyboard · Media and search"
        UrxrKeyboardTarget.TERMINAL -> "Keyboard · Terminal"
        UrxrKeyboardTarget.MOONLIGHT -> "Keyboard · Desktop"
    }

    Surface(
        modifier = Modifier.widthIn(max = 860.dp),
        color = HelixControl,
        shape = RoundedCornerShape(CornerXLarge),
        border = HelixEdge.Panel,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = targetLabel,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontSize = 16.sp,
                        lineHeight = 24.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KeyboardKey(label = "Esc", onClick = onEscape)
                    HelixButton(
                        label = "Close",
                        onClick = onClose,
                        variant = HelixButtonVariant.Tertiary,
                        size = HelixButtonSize.Medium,
                    )
                }
            }

            KeyboardCharRow(chars = KEYBOARD_DIGITS, shifted = shifted, onChar = { ch ->
                onChar(ch)
                if (shifted) shifted = false
            })
            KeyboardCharRow(chars = KEYBOARD_ROW_TOP, shifted = shifted, onChar = { ch ->
                onChar(ch)
                if (shifted) shifted = false
            })
            KeyboardCharRow(chars = KEYBOARD_ROW_HOME, shifted = shifted, onChar = { ch ->
                onChar(ch)
                if (shifted) shifted = false
            })

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            ) {
                KeyboardKey(
                    label = "Shift",
                    selected = shifted,
                    onClick = { shifted = !shifted },
                )
                KEYBOARD_ROW_BOTTOM.forEach { base ->
                    val ch = mapShiftedChar(base, shifted)
                    KeyboardKey(
                        label = ch.toString(),
                        onClick = {
                            onChar(ch)
                            if (shifted) shifted = false
                        },
                    )
                }
                KeyboardKey(label = "Backspace", onClick = onBackspace)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            ) {
                KeyboardKey(label = "@", onClick = { onChar('@') })
                KeyboardKey(label = ":", onClick = { onChar(':') })
                KeyboardKey(
                    label = "Space",
                    modifier = Modifier.weight(1f),
                    onClick = { onChar(' ') },
                )
                KeyboardKey(
                    label = "Enter",
                    primary = true,
                    onClick = onEnter,
                )
            }
        }
    }
}

@Composable
private fun KeyboardCharRow(
    chars: List<Char>,
    shifted: Boolean,
    onChar: (Char) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        chars.forEach { base ->
            val ch = mapShiftedChar(base, shifted)
            KeyboardKey(
                label = ch.toString(),
                modifier = Modifier.weight(1f),
                onClick = { onChar(ch) },
            )
        }
    }
}

private fun mapShiftedChar(ch: Char, shifted: Boolean): Char {
    if (!shifted) return ch
    if (ch in 'a'..'z') return ch.uppercaseChar()
    return when (ch) {
        '1' -> '!'
        '2' -> '@'
        '3' -> '#'
        '4' -> '$'
        '5' -> '%'
        '6' -> '^'
        '7' -> '&'
        '8' -> '*'
        '9' -> '('
        '0' -> ')'
        '-' -> '_'
        '=' -> '+'
        '/' -> '?'
        ',' -> '<'
        '.' -> '>'
        else -> ch
    }
}

@Composable
private fun KeyboardKey(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** Null for a key that has no on and off. */
    selected: Boolean? = null,
    primary: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val colors = if (primary) {
        HelixItemColors(HelixAction, HelixOnAction, HelixOnAction, edge = null)
    } else {
        helixItemColors(selected == true, idleContainer = HelixTile)
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .pressScale(interaction)
            .defaultMinSize(minWidth = DockTouchTarget, minHeight = DockTouchTarget)
            .helixItem(colors, RoundedCornerShape(CornerMedium))
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { if (selected != null) this.selected = selected }
            .padding(horizontal = 12.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(
                fontSize = 14.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Medium,
            ),
            color = colors.content,
        )
    }
}

private fun Rect.toUrxrRect(): UrxrRect = UrxrRect(
    left = left,
    top = top,
    right = right,
    bottom = bottom,
)

/** What the glasses are allowed to show right now. */
internal enum class UrxrPresentationContent {
    /** Not signed in to Helix: no session content on the glasses. */
    SIGNED_OUT,

    /** Signed in: the cockpit. */
    COCKPIT,
}

/**
 * Access rule for the glasses display.
 *
 * The Presentation window and its ViewTree owners stay attached across sign-in changes (see
 * [UrxrPresentationHostEffect]); that stability is the crash fix, so the access gate belongs in the content.
 * Only [UrxrPresentationContent.COCKPIT] renders terminals, workspace, streams or monitoring.
 */
internal fun urxrPresentationContent(
    isAuthenticated: Boolean,
): UrxrPresentationContent = if (isAuthenticated) {
    UrxrPresentationContent.COCKPIT
} else {
    UrxrPresentationContent.SIGNED_OUT
}

/**
 * Owns the Compose tree rendered inside the glasses [Presentation] window.
 *
 * A Presentation is a separate window with no ViewTree owners, so a ComposeView in it cannot attach
 * ("ViewTreeLifecycleOwner not found"). This owner belongs to the Presentation, not to the Activity, so the
 * glasses keep rendering while Helix is in the background on the phone.
 *
 * It also provides [OnBackPressedDispatcherOwner]. The glasses window is not an Activity, so nothing on that
 * path supplies the owner, and material3 calls `BackHandler` unconditionally from `ExposedDropdownMenuBox`:
 * without this the workspace screen killed the glasses window with
 * "No NavigationEventDispatcherOwner ... and no OnBackPressedDispatcherOwner ...".
 *
 * One instance covers the whole life of the Presentation. It is never swapped, because the ComposeView is
 * attached to the window once, and Compose reads the ViewTree owners at that moment only.
 */
internal class UrxrPresentationOwner :
    LifecycleOwner,
    ViewModelStoreOwner,
    SavedStateRegistryOwner,
    OnBackPressedDispatcherOwner {
    private val registry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)
    override val viewModelStore = ViewModelStore()
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

    /**
     * Back handling for the Presentation window: open menus and pages register a `BackHandler` here, and back from
     * the glasses runs the latest one. With none registered, back does nothing and the window stays.
     */
    override val onBackPressedDispatcher = OnBackPressedDispatcher()

    init {
        savedState.performAttach()
        savedState.performRestore(null)
        registry.currentState = Lifecycle.State.CREATED
    }

    fun resume() {
        if (registry.currentState == Lifecycle.State.CREATED) {
            registry.currentState = Lifecycle.State.RESUMED
        }
    }

    fun destroy() {
        if (registry.currentState == Lifecycle.State.DESTROYED) return
        registry.currentState = Lifecycle.State.DESTROYED
        viewModelStore.clear()
    }
}

/** Android Presentation helper to render the URXR Cockpit on an external presentation display. */
class UrxrCockpitPresentation(
    outerContext: Context,
    display: Display,
    private val authSession: StateFlow<AuthSessionState>,
    private val streamViewModel: StreamViewModel,
    // Flows, not snapshots: the Presentation outlives the state it was created with, so it must keep observing.
    private val streamUiState: StateFlow<StreamUiState>,
    private val terminalViewModel: TerminalViewModel,
    private val terminalUiState: StateFlow<TerminalUiState>,
    private val workspaceViewModel: WorkspaceViewModel,
    private val workspaceUiState: StateFlow<WorkspaceUiState>,
    private val dashboardViewModel: DashboardViewModel,
    private val monitoringViewModel: MonitoringViewModel? = null,
    private val cursorController: UrxrCursorController? = null,
    private val mediaChooserHost: EmbeddedMediaHost? = null,
    private val spotifyViewModel: SpotifyViewModel? = null,
    private val layoutManager: CockpitLayoutManager? = null,
    private val networkLocation: StateFlow<NetworkLocation>? = null,
    private val houseEnabled: Boolean = false,
    private val houseViewModel: HouseViewModel? = null,
    private val tailnetStatus: StateFlow<TailnetStatus>? = null,
    private val preferredDisplayModeId: Int? = null,
    preferredRefreshRateHz: Float? = null,
    /** Belongs to the phone's window: this one is built again each time the glasses are plugged in. */
    private val settings: SettingsState = SettingsState(),
    private val desktopViewModel: DesktopViewModel? = null,
) : Presentation(outerContext, display) {

    private var owner: UrxrPresentationOwner? = null
    private var activePreferredModeId: Int? = preferredDisplayModeId
    private var activeRefreshRateHz by mutableStateOf(preferredRefreshRateHz)

    fun updatePreferredDisplayMode(mode: DisplayModeCandidate?) {
        val targetModeId = mode?.modeId
        activeRefreshRateHz = mode?.refreshRate
        if (targetModeId != activePreferredModeId) {
            activePreferredModeId = targetModeId
            val win = window
            if (win != null && targetModeId != null && win.attributes.preferredDisplayModeId != targetModeId) {
                win.attributes = win.attributes.apply {
                    preferredDisplayModeId = targetModeId
                }
            }
        }
    }

    override fun show() {
        try {
            super.show()
        } catch (error: WindowManager.InvalidDisplayException) {
            // Dialog adds its window after onStart and never calls onStop when the display is already gone.
            onStop()
            throw error
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val win = window
        val initialModeId = activePreferredModeId
        if (win != null && initialModeId != null) {
            win.attributes = win.attributes.apply {
                preferredDisplayModeId = initialModeId
            }
        }
        // Owners before setContentView: the ComposeView is attached to the window by show(), and Compose
        // resolves its ViewTree owners when it attaches, not when setContent() is called.
        val presentationOwner = UrxrPresentationOwner()
        owner = presentationOwner
        win?.decorView?.let { decor ->
            decor.setViewTreeLifecycleOwner(presentationOwner)
            decor.setViewTreeViewModelStoreOwner(presentationOwner)
            decor.setViewTreeSavedStateRegistryOwner(presentationOwner)
            decor.setViewTreeOnBackPressedDispatcherOwner(presentationOwner)
        }
        val composeView = ComposeView(context).apply {
            setContent {
                // Wraps every branch, not just the cockpit: any panel may register a BackHandler.
                CompositionLocalProvider(LocalOnBackPressedDispatcherOwner provides presentationOwner) {
                    HelixTheme {
                        val session by authSession.collectAsState()
                        ForgetAtSignOut(settings, session.isAuthenticated)
                        val content = urxrPresentationContent(isAuthenticated = session.isAuthenticated)
                        if (content != UrxrPresentationContent.COCKPIT) {
                            UrxrPresentationMessage(text = stringResource(R.string.urxr_signed_out))
                            return@HelixTheme
                        }
                        val providedMediaHost = mediaChooserHost ?: LocalEmbeddedMediaHost.current
                        CompositionLocalProvider(
                            LocalUrxrCursorController provides cursorController,
                            LocalEmbeddedMediaHost provides providedMediaHost,
                            LocalSpotifyViewModel provides spotifyViewModel,
                            LocalCockpitLayoutManager provides layoutManager,
                            LocalNetworkLocation provides networkLocation,
                            LocalHouseEnabled provides houseEnabled,
                            LocalHouse provides houseViewModel,
                            LocalTailnetStatus provides tailnetStatus,
                            LocalWindowSettings provides settings,
                        ) {
                            Box(modifier = Modifier.fillMaxSize().preferredWindowFrameRate(activeRefreshRateHz)) {
                                UrxrExternalCockpit(
                                    streamViewModel = streamViewModel,
                                    terminalViewModel = terminalViewModel,
                                    workspaceViewModel = workspaceViewModel,
                                    dashboardViewModel = dashboardViewModel,
                                    monitoringViewModel = monitoringViewModel,
                                    mediaHost = providedMediaHost,
                                    cursorController = cursorController,
                                    desktopViewModel = desktopViewModel,
                                )
                            }
                        }
                    }
                }
            }
        }
        setContentView(composeView)
    }

    /**
     * Back runs the Compose `BackHandler` callbacks. With none left it does nothing: a Dialog would dismiss itself, and
     * the glasses would go dark and come back with every open tab, stack and menu forgotten.
     */
    @Suppress("DEPRECATION", "MissingSuperCall")
    override fun onBackPressed() {
        val dispatcher = owner?.onBackPressedDispatcher ?: return
        if (dispatcher.hasEnabledCallbacks()) dispatcher.onBackPressed()
    }

    override fun onStart() {
        super.onStart()
        owner?.resume()
        window?.let { win ->
            cursorController?.attachMotionSink(PresentationWindowMotionSink(win))
            cursorController?.attachKeySink(PresentationWindowKeySink(win))
        }
    }

    override fun onStop() {
        cursorController?.attachMotionSink(null)
        cursorController?.attachKeySink(null)
        // Dialog.onStop runs when this Presentation is dismissed, or when the glasses display is pulled while
        // it is shown. The host never shows the same instance twice (each attach builds a new one), so the owner
        // is destroyed here and cannot be re-attached to an already attached ComposeView.
        owner?.destroy()
        owner = null
        window?.decorView?.let { decor ->
            decor.setViewTreeLifecycleOwner(null)
            decor.setViewTreeViewModelStoreOwner(null)
            decor.setViewTreeSavedStateRegistryOwner(null)
            // setViewTreeOnBackPressedDispatcherOwner has no nullable overload; the decor view goes away with the
            // window, so the stale owner is never read again.
        }
        super.onStop()
    }
}

/**
 * Full-screen message shown on the glasses instead of the cockpit while Helix is signed out.
 */
@Composable
private fun UrxrPresentationMessage(text: String) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }
    }
}

/**
 * Observes external presentation displays via [DisplayManager] and mounts [UrxrCockpitPresentation] while
 * [enabled] is true, wiring [mediaChooserHost], [spotifyViewModel] and [cursorController] into the glasses window.
 *
 * [authSession] does not control whether the window exists: the window and its owners stay attached so nothing
 * swaps wholesale at sign-in. It controls what the window renders, see [urxrPresentationContent].
 */
@Composable
fun UrxrPresentationHostEffect(
    presentationManager: UrxrPresentationManager,
    enabled: Boolean,
    authSession: StateFlow<AuthSessionState>,
    streamViewModel: StreamViewModel,
    streamUiState: StateFlow<StreamUiState>,
    terminalViewModel: TerminalViewModel,
    terminalUiState: StateFlow<TerminalUiState>,
    workspaceViewModel: WorkspaceViewModel,
    workspaceUiState: StateFlow<WorkspaceUiState>,
    dashboardViewModel: DashboardViewModel,
    monitoringViewModel: MonitoringViewModel,
    spatialViewModel: SpatialViewModel,
    cursorController: UrxrCursorController,
    mediaChooserHost: EmbeddedMediaHost,
    spotifyViewModel: SpotifyViewModel,
    desktopViewModel: DesktopViewModel? = null,
) {
    // The glasses window is a composition of its own, so what the settings need is handed over.
    val layoutManager = LocalCockpitLayoutManager.current
    val networkLocation = LocalNetworkLocation.current
    val houseEnabled = LocalHouseEnabled.current
    val houseViewModel = LocalHouse.current
    val tailnetStatus = LocalTailnetStatus.current
    // The ones of the phone: what was typed on the glasses is still there when they are unplugged.
    val settings = rememberSettingsState()
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val screenshot = LocalUrxrScreenshot.current
    val latestMediaHost by rememberUpdatedState(mediaChooserHost)
    val latestCursor by rememberUpdatedState(cursorController)

    DisposableEffect(context, lifecycle, enabled, screenshot) {
        if (!enabled) {
            spatialViewModel.setUrxrPresentationActive(false)
            return@DisposableEffect onDispose {}
        }

        val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        var activePresentation: UrxrCockpitPresentation? = null

        fun setActivePresentation(presentation: UrxrCockpitPresentation?) {
            activePresentation = presentation
            screenshot?.presentation = presentation
            spatialViewModel.setUrxrPresentationActive(presentation != null)
        }

        fun syncPresentation() {
            val display = presentationManager.getExternalPresentationDisplay()
            if (display == null) {
                activePresentation?.let { runCatching { it.dismiss() } }
                setActivePresentation(null)
                return
            }
            if (activePresentation?.display?.displayId == display.displayId && activePresentation?.isShowing == true) {
                activePresentation?.updatePreferredDisplayMode(presentationManager.getPreferredDisplayMode(display))
                return
            }
            activePresentation?.let { runCatching { it.dismiss() } }
            val preferredMode = presentationManager.getPreferredDisplayMode(display)
            val presentation = UrxrCockpitPresentation(
                outerContext = context,
                display = display,
                authSession = authSession,
                streamViewModel = streamViewModel,
                streamUiState = streamUiState,
                terminalViewModel = terminalViewModel,
                terminalUiState = terminalUiState,
                workspaceViewModel = workspaceViewModel,
                workspaceUiState = workspaceUiState,
                dashboardViewModel = dashboardViewModel,
                monitoringViewModel = monitoringViewModel,
                cursorController = latestCursor,
                mediaChooserHost = latestMediaHost,
                spotifyViewModel = spotifyViewModel,
                layoutManager = layoutManager,
                networkLocation = networkLocation,
                houseEnabled = houseEnabled,
                houseViewModel = houseViewModel,
                tailnetStatus = tailnetStatus,
                preferredDisplayModeId = preferredMode?.modeId,
                preferredRefreshRateHz = preferredMode?.refreshRate,
                settings = settings,
                desktopViewModel = desktopViewModel,
            )
            presentation.setOnDismissListener {
                if (activePresentation === presentation) setActivePresentation(null)
            }
            runCatching {
                presentation.show()
                setActivePresentation(presentation)
            }.onFailure {
                setActivePresentation(null)
            }
        }

        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = syncPresentation()
            override fun onDisplayChanged(displayId: Int) = syncPresentation()
            override fun onDisplayRemoved(displayId: Int) = syncPresentation()
        }
        displayManager?.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
        // A singleTop USB attach intent is delivered to the running activity and followed by onResume, with no
        // display add/change callback when the display is already up, so re-sync on resume as well.
        val resumeObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) syncPresentation()
        }
        lifecycle.addObserver(resumeObserver)
        syncPresentation()

        onDispose {
            lifecycle.removeObserver(resumeObserver)
            displayManager?.unregisterDisplayListener(listener)
            activePresentation?.let { runCatching { it.dismiss() } }
            setActivePresentation(null)
        }
    }
}
