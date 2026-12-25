@file:OptIn(ExperimentalMaterial3Api::class)

package com.onyxlens.helix.ui.panels

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import com.onyxlens.helix.ui.parts.HelixMenu
import com.onyxlens.helix.ui.parts.HelixMenuItem
import com.onyxlens.helix.ui.settings.SettingsScreen
import com.onyxlens.helix.ui.cockpit.DockRow
import com.onyxlens.helix.ui.cockpit.DockTouchTarget
import com.onyxlens.helix.ui.cockpit.DockWhole
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.MonitoringViewModel
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.theme.CornerLarge
import com.onyxlens.helix.ui.theme.HelixError
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixMotion
import com.onyxlens.helix.ui.theme.helixItem
import com.onyxlens.helix.ui.theme.helixItemColors
import com.onyxlens.helix.ui.theme.pressScale
import com.onyxlens.helix.ui.theme.rememberReducedMotion
import com.onyxlens.helix.ui.workspace.WorkspaceAlerts
import com.onyxlens.helix.ui.workspace.WorkspaceLinks
import com.onyxlens.helix.ui.workspace.WorkspacePanel
import kotlin.math.roundToInt
import androidx.compose.runtime.compositionLocalOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.material3.ExperimentalMaterial3Api

// ---------------------------------------------------------------------------------------------
// Header (the status strip is gone: the dock's status chip is the one connection status)
// ---------------------------------------------------------------------------------------------

/** Shared process-level LAN/WAN state backed by [com.onyxlens.helix.tailnet.HomeNetworkMonitor]. */
val LocalNetworkLocation = compositionLocalOf<StateFlow<NetworkLocation>?> { null }

/**
 * Observes the shared [LocalNetworkLocation] when provided (reacting immediately to network changes),
 * falling back to periodic DNS polling in isolated previews or UI tests.
 */
@Composable
fun rememberNetworkLocation(
    intervalMs: Long = 30_000L,
    probeHost: String = NetworkLocationClassifier.DEFAULT_HOST,
): NetworkLocation {
    val shared = LocalNetworkLocation.current
    if (shared != null) {
        return shared.collectAsStateWithLifecycle().value
    }
    val classifier = remember(probeHost) { NetworkLocationClassifier(host = probeHost) }
    val state = produceState(NetworkLocation.CHECKING, classifier) {
        while (true) {
            value = classifier.check()
            delay(intervalMs)
        }
    }
    return state.value
}

/** Dismissible error line shown under the header (sign-in, WOL, snippet and homelab errors). */
@Composable
fun ErrorBanner(message: String, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Surface(color = HelixError.copy(alpha = 0.18f), modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.labelMedium,
                color = HelixError,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onDismiss, modifier = Modifier.size(DockTouchTarget)) {
                Icon(
                    HelixIcons.Close,
                    contentDescription = "Dismiss error",
                    tint = HelixError,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

/**
 * Session management as a full-size dialog, so opening it never tears down the stream SurfaceView or the
 * terminal underneath.
 */
@Composable
fun SessionDialog(
    dashboardViewModel: DashboardViewModel,
    onClose: () -> Unit,
) {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
            SessionPanel(dashboardViewModel, onClose)
        }
    }
}

/** Session management (silent refresh, Authentik config, sign out) reachable while signed in. */
@Composable
fun SessionPanel(
    dashboardViewModel: DashboardViewModel,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dashboardUiState by dashboardViewModel.uiState.collectAsStateWithLifecycle()
    SettingsScreen(
        sessionState = dashboardUiState.authState,
        isLoading = dashboardUiState.isLoading,
        errorMessage = dashboardUiState.errorMessage,
        onSilentRefresh = dashboardViewModel::silentRefresh,
        onSignOut = dashboardViewModel::signOut,
        onUpdateConfig = dashboardViewModel::updateAuthentikConfig,
        onClose = onClose,
        modifier = modifier,
    )
}

/** Nav icon for each cockpit area, shared by the Home Space tabs and the phone bottom bar. */
internal fun CockpitArea.icon(): ImageVector = when (this) {
    CockpitArea.STREAM -> HelixIcons.Screen
    CockpitArea.TERMINAL -> HelixIcons.Terminal
    CockpitArea.WORKSPACE -> HelixIcons.Stack
    CockpitArea.HOUSE -> HelixIcons.House
}

/**
 * Home Space area tabs: 48dp tall, icon plus label, or the icons alone in a dock without room for the labels. The
 * selected fill is the shared one and slides between tabs (a snap under reduced motion).
 */
@Composable
fun AreaTabs(
    areas: List<CockpitArea>,
    selected: CockpitArea,
    onSelect: (CockpitArea) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val reduced = rememberReducedMotion()
    // Measured tab span (x, width) in px, so the indicator can travel between tabs.
    val spans = remember { mutableStateMapOf<Int, Pair<Int, Int>>() }
    val span = spans[areas.indexOf(selected)]
    val spec = if (reduced) snap<Dp>() else tween<Dp>(HelixMotion.STANDARD_MS, easing = HelixMotion.StandardEasing)
    val indicatorX by animateDpAsState(with(density) { (span?.first ?: 0).toDp() }, spec, label = "tabIndicatorX")
    val indicatorW by animateDpAsState(with(density) { (span?.second ?: 0).toDp() }, spec, label = "tabIndicatorW")
    Box(modifier = modifier) {
        // Not a part of the width of the tabs: that would make them as wide as they were before.
        if (span != null) Box(modifier = Modifier.matchParentSize()) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    // Defer animated indicator width & x offset into layout so animation frames skip composition.
                    .layout { measurable, constraints ->
                        val widthPx = indicatorW.roundToPx().coerceAtLeast(0)
                        val placeable = measurable.measure(constraints.copy(minWidth = widthPx, maxWidth = widthPx))
                        layout(widthPx, placeable.height) {
                            placeable.placeRelative(indicatorX.roundToPx(), 0)
                        }
                    }
                    .height(DockTouchTarget)
                    .helixItem(helixItemColors(selected = true), RoundedCornerShape(CornerLarge)),
            )
        }
        DockRow {
            areas.forEachIndexed { index, area ->
                val isSelected = area == selected
                val interaction = remember(area) { MutableInteractionSource() }
                val tint by animateColorAsState(
                    if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    tween(HelixMotion.FAST_MS, easing = HelixMotion.StandardEasing),
                    label = "tabTint",
                )
                DockRow(
                    modifier = Modifier
                        .pressScale(interaction)
                        .onGloballyPositioned { spans[index] = it.positionInParent().x.roundToInt() to it.size.width }
                        .heightIn(min = DockTouchTarget)
                        .clip(RoundedCornerShape(CornerLarge))
                        .selectable(
                            selected = isSelected,
                            interactionSource = interaction,
                            indication = LocalIndication.current,
                            role = Role.Tab,
                            onClick = { onSelect(area) },
                        )
                        .semantics { contentDescription = area.title }
                        .padding(horizontal = 16.dp),
                    gap = 8.dp,
                ) {
                    Icon(area.icon(), contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                    DockWhole {
                        Text(area.title, style = MaterialTheme.typography.titleSmall, color = tint, maxLines = 1)
                    }
                }
            }
        }
    }
}

/** A thin bar under the header while homelab data loads (replaces the old strip spinner). */
@Composable
fun HeaderLoadingBar(isLoading: Boolean) {
    if (isLoading) {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(2.dp), color = MaterialTheme.colorScheme.primary)
    }
}

/** The three-dots menu. Rows come from [overflowMenuEntries]; the caller maps each [OverflowAction] to behaviour. */
@Composable
fun OverflowMenuButton(entries: List<OverflowEntry>, onAction: (OverflowEntry) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    Box {
        IconButton(
            onClick = { open = true },
            interactionSource = interaction,
            modifier = Modifier.size(DockTouchTarget).pressScale(interaction),
        ) {
            Icon(HelixIcons.More, contentDescription = "Menu", modifier = Modifier.size(20.dp))
        }
        HelixMenu(expanded = open, onDismiss = { open = false }) {
            entries.forEach { entry ->
                HelixMenuItem(
                    label = entry.label,
                    danger = entry.action == OverflowAction.SIGN_OUT,
                    onClick = {
                        open = false
                        onAction(entry)
                    },
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Right wing: Workspace, with the alerts as its first item
// ---------------------------------------------------------------------------------------------

@Composable
fun RightWingPanel(
    nav: PanelNavState,
    onNavChange: (PanelNavState) -> Unit,
    dashboardViewModel: DashboardViewModel,
    workspaceViewModel: WorkspaceViewModel,
    links: WorkspaceLinks,
    modifier: Modifier = Modifier,
    monitoringViewModel: MonitoringViewModel? = null,
) {
    WorkspacePanel(
        dashboardViewModel = dashboardViewModel,
        workspaceViewModel = workspaceViewModel,
        monitoringViewModel = monitoringViewModel,
        links = links,
        alertsOpen = nav.rightTab == RightTab.ALERTS,
        onAlertsOpenChange = { open ->
            onNavChange(nav.copy(rightTab = if (open) RightTab.ALERTS else RightTab.WORKSPACE))
        },
        modifier = modifier,
    ) {
        WorkspaceAlerts(
            dashboardViewModel = dashboardViewModel,
            workspaceViewModel = workspaceViewModel,
            monitoringViewModel = monitoringViewModel,
            onOpenHost = { host ->
                // The alert may be newer than what was read of this host, and selecting it again reads nothing.
                if (host.id == workspaceViewModel.uiState.value.selectedHostId) workspaceViewModel.refresh()
                dashboardViewModel.selectHost(host.id)
                onNavChange(nav.copy(rightTab = RightTab.WORKSPACE))
            },
        )
    }
}

/** Unused-height helper kept private to avoid import churn in callers. */
@Composable
internal fun PanelDivider() {
    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
}
