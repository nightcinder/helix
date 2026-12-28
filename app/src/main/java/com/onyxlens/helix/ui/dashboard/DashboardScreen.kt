package com.onyxlens.helix.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onyxlens.helix.ui.parts.HelixMenuHost
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.WolWakeResult
import com.onyxlens.helix.core.spatial.WorkspaceDisplayBackend
import com.onyxlens.helix.ui.auth.AuthScreen
import com.onyxlens.helix.ui.layout.CockpitLayoutMode
import com.onyxlens.helix.ui.layout.LocalCockpitLayoutManager
import com.onyxlens.helix.ui.settings.LocalWindowSettings
import com.onyxlens.helix.ui.settings.rememberWindowSettings
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.DesktopViewModel
import com.onyxlens.helix.ui.state.MonitoringViewModel
import com.onyxlens.helix.ui.spatial.PixelTrackpadDeck
import com.onyxlens.helix.ui.spatial.shouldShowTrackpadDeck
import com.onyxlens.helix.ui.spatial.trackpadDeckSessionKey
import com.onyxlens.helix.ui.state.SpatialViewModel
import com.onyxlens.helix.ui.state.StreamUiState
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.TreeViewModel
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.theme.CornerLarge
import com.onyxlens.helix.ui.theme.HelixEdge
import com.onyxlens.helix.ui.theme.HelixError
import com.onyxlens.helix.ui.theme.HelixErrorContainer
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixMeter
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import com.onyxlens.helix.ui.theme.HelixTextStrong
import com.onyxlens.helix.ui.theme.HelixTile
import com.onyxlens.helix.ui.theme.LocalHelixFormFactor
import com.onyxlens.helix.ui.theme.helixFormFactor
import com.onyxlens.helix.ui.tree.HelixTreeApp
import com.onyxlens.helix.ui.panels.CockpitArea
import com.onyxlens.helix.ui.panels.HelixPanelsHost

enum class DashboardDestination(
    val title: String,
    val icon: ImageVector,
) {
    HOSTS("Hosts", HelixIcons.Host),
    DESKTOP("Desktop", HelixIcons.Screen),
    SPATIAL("Spatial", HelixIcons.Cube),
    TERMINAL("Terminal", HelixIcons.Terminal),
    WORKSPACE("Workspace", HelixIcons.Stack),
    SNIPPETS("Snippets", HelixIcons.Code),
}

/**
 * Concept B entry point. The sign-in screen gates everything; once authenticated the panel cockpit
 * (see ui/panels) renders for phone/tablet, Android XR Home Space and Android XR Full Space.
 */
@Composable
fun DashboardScreen(
    viewModel: DashboardViewModel,
    terminalViewModel: TerminalViewModel? = null,
    workspaceViewModel: WorkspaceViewModel? = null,
    streamViewModel: StreamViewModel? = null,
    spatialViewModel: SpatialViewModel? = null,
    monitoringViewModel: MonitoringViewModel? = null,
    treeViewModel: TreeViewModel? = null,
    desktopViewModel: DesktopViewModel? = null,
    initialDestination: DashboardDestination = DashboardDestination.HOSTS,
    initialPanelId: String? = null,
    onDetachWindow: (String) -> Unit = {},
    onRequestFullSpace: () -> Unit = { spatialViewModel?.setFullSpace() },
    onRequestHomeSpace: () -> Unit = { spatialViewModel?.setHomeSpace() },
    modifier: Modifier = Modifier,
) {
    val isAuthenticated by viewModel.uiState.collectSliceWithLifecycle { it.authState.isAuthenticated }

    if (!isAuthenticated) {
        val authUiState by viewModel.uiState.collectAsStateWithLifecycle()
        AuthScreen(
            config = authUiState.authState.config,
            isLoading = authUiState.isLoading,
            errorMessage = authUiState.errorMessage,
            onSignIn = { viewModel.signInWithPasskey() },
            onSaveServers = viewModel::updateAuthentikConfig,
        )
        return
    }

    val activeSpatialVm = spatialViewModel
    val activeStreamVm = streamViewModel
    val activeTerminalVm = terminalViewModel
    val activeWorkspaceVm = workspaceViewModel
    if (activeSpatialVm == null || activeStreamVm == null) {
        CockpitInitializingPlaceholder(modifier)
        return
    }
    if (activeTerminalVm == null || activeWorkspaceVm == null) {
        CockpitInitializingPlaceholder(modifier)
        return
    }

    val spatialUiState by activeSpatialVm.uiState.collectAsStateWithLifecycle()

    val layoutMode = LocalCockpitLayoutManager.current?.mode?.collectAsStateWithLifecycle()?.value
        ?: CockpitLayoutMode.PANELS
    // Above the trackpad deck, which only covers the layout: a round trip through it is not a switch to Tree.
    LaunchedEffect(layoutMode, treeViewModel) {
        if (layoutMode != CockpitLayoutMode.TREE) treeViewModel?.setStreamFocusPending(true)
    }

    // Glasses attached (USB or a DP Alt Mode presentation display): the phone screen is the trackpad, not an
    // opt-in screen. Backing out is remembered against the current glasses session, so the cockpit stays put
    // until the glasses are re-attached or the presentation comes up again.
    val glasses = spatialUiState.isUrxrGlasses
    val leaveDeck = { activeSpatialVm.setTrackpadDismissed(trackpadDeckSessionKey(spatialUiState)) }
    val deckShown = shouldShowTrackpadDeck(spatialUiState, spatialUiState.dismissedTrackpadKey)
    // Above the deck and both layouts, so that none of them coming or going drops what was typed.
    val uncover = { if (deckShown) leaveDeck() }
    // Glasses that show the cockpit show the question too, and need the trackpad to answer it.
    val settings = rememberWindowSettings(uncover = { if (!spatialUiState.urxrPresentationActive) uncover() })
    if (deckShown) {
        Box(modifier = modifier.fillMaxSize()) {
            PixelTrackpadDeck(
                streamViewModel = activeStreamVm,
                terminalViewModel = activeTerminalVm,
                dashboardViewModel = viewModel,
                spatialViewModel = activeSpatialVm,
            )
            OutlinedButton(
                onClick = leaveDeck,
                modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(8.dp),
            ) {
                Text("Back to cockpit")
            }
        }
        return
    }

    val panelsInitialArea = remember(initialDestination) {
        resolvePanelsInitialArea(
            initialDestination = initialDestination,
            streamUiState = activeStreamVm.uiState.value,
        )
    }

    CompositionLocalProvider(
        LocalHelixFormFactor provides helixFormFactor(spatialUiState.isAndroidXr),
        LocalWindowSettings provides settings,
    ) {
        HelixMenuHost(modifier = modifier) {
            if (layoutMode == CockpitLayoutMode.TREE && treeViewModel != null) {
                HelixTreeApp(
                    dashboardViewModel = viewModel,
                    terminalViewModel = activeTerminalVm,
                    streamViewModel = activeStreamVm,
                    spatialViewModel = activeSpatialVm,
                    treeViewModel = treeViewModel,
                    onDetachWindow = onDetachWindow,
                    onRequestFullSpace = onRequestFullSpace,
                    onRequestHomeSpace = onRequestHomeSpace,
                    initialPanelId = initialPanelId,
                    monitoringViewModel = monitoringViewModel,
                    onOpenTrackpad = if (glasses) ({ activeSpatialVm.setTrackpadDismissed(null) }) else null,
                    desktopViewModel = desktopViewModel,
                )
            } else {
                HelixPanelsHost(
                    dashboardViewModel = viewModel,
                    terminalViewModel = activeTerminalVm,
                    workspaceViewModel = activeWorkspaceVm,
                    streamViewModel = activeStreamVm,
                    spatialViewModel = activeSpatialVm,
                    monitoringViewModel = monitoringViewModel,
                    initialArea = panelsInitialArea,
                    onDetachWindow = onDetachWindow,
                    onRequestFullSpace = onRequestFullSpace,
                    onRequestHomeSpace = onRequestHomeSpace,
                    onOpenTrackpad = if (glasses) ({ activeSpatialVm.setTrackpadDismissed(null) }) else null,
                    desktopViewModel = desktopViewModel,
                )
            }
        }
    }
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun CockpitInitializingPlaceholder(modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text("Cockpit initializing...", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

internal fun isActiveMoonlightStream(streamUiState: StreamUiState): Boolean {
    val s = streamUiState.streamState
    val activeStatus = s.status == StreamConnectionStatus.Connecting ||
        s.status == StreamConnectionStatus.Pairing ||
        s.status == StreamConnectionStatus.Connected
    return activeStatus
}

internal fun resolvePanelsInitialArea(
    initialDestination: DashboardDestination,
    streamUiState: StreamUiState,
): CockpitArea = when {
    isActiveMoonlightStream(streamUiState) -> CockpitArea.STREAM
    initialDestination == DashboardDestination.TERMINAL -> CockpitArea.TERMINAL
    initialDestination == DashboardDestination.WORKSPACE -> CockpitArea.WORKSPACE
    else -> CockpitArea.STREAM
}

@Composable
fun DisplayBackendPill(backend: WorkspaceDisplayBackend) {
    val (pillBg, iconTint) = when (backend) {
        is WorkspaceDisplayBackend.AndroidXrSpatial -> HelixTile to HelixTextStrong
        is WorkspaceDisplayBackend.Urxr3Dof -> HelixTile to HelixTextStrong
        is WorkspaceDisplayBackend.ExternalPresentation -> HelixTile to HelixTextStrong
        WorkspaceDisplayBackend.Standard2D -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
    }

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(CornerLarge))
            .background(pillBg)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = HelixIcons.Cube,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(12.dp),
        )
        Text(
            text = backend.displayLabel,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = iconTint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun WolStatusBanner(status: WolWakeResult, onDismiss: () -> Unit) {
    val bgColor = if (status.success) HelixTile else HelixErrorContainer
    val textColor = if (status.success) HelixTextStrong else HelixError

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(bgColor)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(HelixIcons.Power, contentDescription = null, tint = textColor, modifier = Modifier.size(16.dp))
            Text(
                text = "WOL: ${status.message ?: if (status.success) "Magic packet transmitted to ${status.deviceName ?: status.macAddress}" else "Failed to send magic packet"}",
                color = textColor,
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
            )
        }
    }
}

@Composable
fun MetricGaugeCard(
    title: String,
    value: String,
    subtitle: String,
    /** Null when the metric has no meaningful 0..1 fill (no bar is drawn, the row keeps its height). */
    progress: Double?,
    accentColor: Color,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = RoundedCornerShape(CornerLarge),
        border = HelixEdge.Tile,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(text = title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
                color = accentColor,
            )
            if (progress != null) {
                HelixMeter(fraction = { progress.toFloat() }, color = HelixTextSecondary)
            } else {
                androidx.compose.foundation.layout.Spacer(Modifier.height(4.dp))
            }
            Text(text = subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
