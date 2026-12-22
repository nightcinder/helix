@file:OptIn(ExperimentalMaterial3Api::class)

package com.onyxlens.helix.ui.panels

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Tv
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.TextButton
import androidx.compose.foundation.clickable
import com.onyxlens.helix.ui.settings.SettingsScreen
import com.onyxlens.helix.ui.spotify.LocalSpotifyViewModel
import com.onyxlens.helix.ui.cockpit.DockTouchTarget
import com.onyxlens.helix.ui.cockpit.SectionLabel
import com.onyxlens.helix.ui.cockpit.WorkspaceOverviewPanel
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.saveable.rememberSaveable
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.ui.auth.AuthScreen
import com.onyxlens.helix.ui.snippets.SnippetsScreen
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onyxlens.helix.core.model.LiveHostMetrics
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.ui.cockpit.showWakeBolt
import com.onyxlens.helix.ui.dashboard.MetricGaugeCard
import com.onyxlens.helix.ui.dashboard.WolStatusBanner
import com.onyxlens.helix.ui.monitoring.AlertCountBadge
import com.onyxlens.helix.ui.monitoring.AlertsFeedPanel
import com.onyxlens.helix.ui.monitoring.PrometheusHostMetricsSection
import com.onyxlens.helix.ui.resolveHostStatus
import com.onyxlens.helix.ui.state.DashboardUiState
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.MonitoringUiState
import com.onyxlens.helix.ui.state.MonitoringViewModel
import com.onyxlens.helix.ui.state.StreamUiState
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalUiState
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.WorkspaceUiState
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.stream.StreamScreen
import com.onyxlens.helix.ui.terminal.TerminalScreen
import com.onyxlens.helix.ui.theme.AmberAccent
import com.onyxlens.helix.ui.theme.CornerMedium
import com.onyxlens.helix.ui.theme.CyanPrimary
import com.onyxlens.helix.ui.theme.EmeraldAccent
import com.onyxlens.helix.ui.theme.HelixFilterChip
import com.onyxlens.helix.ui.theme.HelixMotion
import com.onyxlens.helix.ui.theme.RoseError
import com.onyxlens.helix.ui.theme.pressScale
import com.onyxlens.helix.ui.theme.rememberReducedMotion
import com.onyxlens.helix.ui.theme.ShapeFull
import com.onyxlens.helix.ui.theme.ShapeTabIndicator
import com.onyxlens.helix.ui.workspace.WorkspaceTreeScreen
import kotlin.math.roundToInt
import androidx.compose.runtime.compositionLocalOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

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
    Surface(color = RoseError.copy(alpha = 0.18f), modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.labelMedium,
                color = RoseError,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onDismiss, modifier = Modifier.size(DockTouchTarget)) {
                Icon(Icons.Default.Close, contentDescription = "Dismiss error", tint = RoseError, modifier = Modifier.size(16.dp))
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
    CockpitArea.STREAM -> Icons.Default.Tv
    CockpitArea.TERMINAL -> Icons.Default.Terminal
    CockpitArea.WORKSPACE -> Icons.Default.Layers
}

/**
 * Home Space area tabs: 48dp tall, icon plus label. Only the indicator carries the accent: the selected label is
 * plain onSurface, the rest recede. The 3dp primary indicator slides between tabs (a snap under reduced motion).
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
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            areas.forEachIndexed { index, area ->
                val isSelected = area == selected
                val interaction = remember(area) { MutableInteractionSource() }
                val tint by animateColorAsState(
                    if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    tween(HelixMotion.FAST_MS, easing = HelixMotion.StandardEasing),
                    label = "tabTint",
                )
                Row(
                    modifier = Modifier
                        .pressScale(interaction)
                        .onGloballyPositioned { spans[index] = it.positionInParent().x.roundToInt() to it.size.width }
                        .heightIn(min = DockTouchTarget)
                        .clip(RoundedCornerShape(CornerMedium))
                        .selectable(
                            selected = isSelected,
                            interactionSource = interaction,
                            indication = LocalIndication.current,
                            role = Role.Tab,
                            onClick = { onSelect(area) },
                        )
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(area.icon(), contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                    Text(area.title, style = MaterialTheme.typography.titleSmall, color = tint, maxLines = 1)
                }
            }
        }
        if (span != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    // Defer animated indicator width & x offset into layout so animation frames skip composition.
                    .layout { measurable, constraints ->
                        val widthPx = indicatorW.roundToPx().coerceAtLeast(0)
                        val placeable = measurable.measure(constraints.copy(minWidth = widthPx, maxWidth = widthPx))
                        layout(widthPx, placeable.height) {
                            placeable.placeRelative(indicatorX.roundToPx(), 0)
                        }
                    }
                    .height(3.dp)
                    .clip(ShapeTabIndicator)
                    .background(MaterialTheme.colorScheme.primary),
            )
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
            Icon(Icons.Default.MoreVert, contentDescription = "Menu", modifier = Modifier.size(20.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            entries.forEach { entry ->
                DropdownMenuItem(
                    text = { Text(entry.label) },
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
// Center panel: Moonlight stream (edge-to-edge while actively streaming)
// ---------------------------------------------------------------------------------------------

@Composable
fun CenterPanel(
    streamViewModel: StreamViewModel,
    dashboardViewModel: DashboardViewModel,
    modifier: Modifier = Modifier,
    monitoringViewModel: MonitoringViewModel? = null,
    /** Phone: stream settings open as a bottom sheet instead of the right-hand sheet. */
    phone: Boolean = false,
) {
    // StreamScreen is the only child, so it and its SurfaceView stay mounted across connects. The host chips
    // live inside its launch card and are only composed while the card is showing. The streaming controls live in
    // the header / dock, so the well itself stays chrome-free.
    StreamScreen(
        viewModel = streamViewModel,
        modifier = modifier.fillMaxSize(),
        controlsInHeader = true,
        settingsAsBottomSheet = phone,
        hostPicker = {
            StreamLaunchHostPicker(
                streamViewModel = streamViewModel,
                dashboardViewModel = dashboardViewModel,
                monitoringViewModel = monitoringViewModel,
            )
        },
    )
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun StreamLaunchHostPicker(
    streamViewModel: StreamViewModel,
    dashboardViewModel: DashboardViewModel,
    monitoringViewModel: MonitoringViewModel?,
) {
    val selectedId by streamViewModel.uiState.collectSliceWithLifecycle { it.selectedHost?.id }
    val hostUpByKey = monitoringViewModel?.uiState?.collectSliceWithLifecycle {
        it.snapshot.hostUpByKey
    }?.value.orEmpty()
    HostPicker(
        dashboardViewModel = dashboardViewModel,
        selectedId = selectedId,
        onSelect = streamViewModel::selectHost,
        compact = true,
        hostUpByKey = hostUpByKey,
    )
}

// ---------------------------------------------------------------------------------------------
// Left wing: terminal with host + snippet quick bar
// ---------------------------------------------------------------------------------------------

@Composable
fun TerminalPanel(
    terminalViewModel: TerminalViewModel,
    dashboardViewModel: DashboardViewModel,
    nav: PanelNavState,
    onNavChange: (PanelNavState) -> Unit,
    modifier: Modifier = Modifier,
    showSnippets: Boolean = true,
    monitoringViewModel: MonitoringViewModel? = null,
) {
    val activeTabHostId by terminalViewModel.uiState.collectSliceWithLifecycle {
        it.activeTab?.target?.hostId
    }
    val snippetsOpen = nav.leftTab == LeftTab.SNIPPETS
    Column(modifier = modifier.fillMaxSize()) {
        if (snippetsOpen) {
            val dashboardUiState by dashboardViewModel.uiState.collectAsStateWithLifecycle()
            // The active terminal tab's host is only the starting value. A pick lasts while Snippets is open.
            var pickedHostId by rememberSaveable { mutableStateOf<Long?>(null) }
            val targetHostId = PanelNavState.snippetTargetHostId(
                pickedHostId = pickedHostId,
                activeTabHostId = activeTabHostId,
                selectedHostId = dashboardUiState.selectedHost?.id,
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SectionLabel("Snippets", modifier = Modifier.weight(1f))
                TextButton(onClick = { onNavChange(nav.copy(leftTab = LeftTab.TERMINAL)) }) {
                    Text("Back to terminal", color = CyanPrimary)
                }
            }
            SnippetsScreen(
                snippets = dashboardUiState.snippets,
                hosts = dashboardUiState.hosts,
                selectedHostId = targetHostId,
                lastOutput = dashboardUiState.lastSnippetOutput,
                isLoading = dashboardUiState.isLoading,
                onSelectHost = {
                    pickedHostId = it
                    dashboardViewModel.selectHost(it)
                },
                onExecuteSnippet = dashboardViewModel::executeSnippet,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        } else {
            SnippetResultLeaf(dashboardViewModel = dashboardViewModel)
            TerminalScreen(
                viewModel = terminalViewModel,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                tabBarActions = {
                    TerminalTabBarActions(
                        terminalViewModel = terminalViewModel,
                        dashboardViewModel = dashboardViewModel,
                        monitoringViewModel = monitoringViewModel,
                        showSnippets = showSnippets,
                        onOpenSnippets = { onNavChange(nav.copy(leftTab = LeftTab.SNIPPETS)) },
                    )
                },
            )
        }
    }
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun SnippetResultLeaf(dashboardViewModel: DashboardViewModel) {
    val lastSnippetOutput by dashboardViewModel.uiState.collectSliceWithLifecycle {
        it.lastSnippetOutput
    }
    SnippetResultCard(
        lastResult = lastSnippetOutput,
        onDismissResult = dashboardViewModel::clearSnippetOutput,
    )
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun TerminalTabBarActions(
    terminalViewModel: TerminalViewModel,
    dashboardViewModel: DashboardViewModel,
    monitoringViewModel: MonitoringViewModel?,
    showSnippets: Boolean,
    onOpenSnippets: () -> Unit,
) {
    val hosts by dashboardViewModel.uiState.collectSliceWithLifecycle { it.hosts }
    val healthSummary by dashboardViewModel.uiState.collectSliceWithLifecycle { it.healthSummary }
    val hostUpByKey = monitoringViewModel?.uiState?.collectSliceWithLifecycle {
        it.snapshot.hostUpByKey
    }?.value.orEmpty()

    HostPickerButton(
        hosts = hosts,
        onOpenSsh = terminalViewModel::openHostSshTab,
        onWake = dashboardViewModel::wakeHost,
        showWake = { showWakeBolt(resolveHostStatus(it, healthSummary, hostUpByKey)) },
    )
    if (showSnippets) {
        TextButton(
            onClick = onOpenSnippets,
            modifier = Modifier.height(DockTouchTarget),
        ) {
            Icon(Icons.Default.PlayArrow, contentDescription = null, tint = CyanPrimary, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text("Snippets", color = CyanPrimary, fontSize = 12.sp)
        }
    }
}

/** "+" on the terminal tab row: opens a host picker that starts an SSH session (wake button per host). */
@Composable
private fun HostPickerButton(
    hosts: List<TermixHost>,
    onOpenSsh: (TermixHost) -> Unit,
    onWake: (TermixHost) -> Unit,
    showWake: (TermixHost) -> Boolean,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.size(DockTouchTarget)) {
            Icon(Icons.Default.Add, contentDescription = "New terminal session", tint = CyanPrimary)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (hosts.isEmpty()) {
                DropdownMenuItem(text = { Text("No hosts available") }, onClick = { open = false }, enabled = false)
            }
            hosts.forEach { host ->
                DropdownMenuItem(
                    text = { Text(host.displayName, maxLines = 1) },
                    leadingIcon = { Icon(Icons.Default.Terminal, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    // Wake only for hosts that are down, same rule as the host chips (showWakeBolt).
                    trailingIcon = if (showWake(host)) {
                        {
                            IconButton(onClick = { open = false; onWake(host) }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Default.FlashOn, contentDescription = "Wake ${host.displayName}", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                            }
                        }
                    } else {
                        null
                    },
                    onClick = { open = false; onOpenSsh(host) },
                )
            }
        }
    }
}

@Composable
private fun SnippetResultCard(
    lastResult: com.onyxlens.helix.core.model.SnippetExecutionResult?,
    onDismissResult: () -> Unit,
) {
    val result = lastResult ?: return
    val color = if (result.success) EmeraldAccent else RoseError
    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (result.success) "snippet ok" else "snippet failed",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = color,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismissResult, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "Dismiss snippet output", modifier = Modifier.size(14.dp))
                }
            }
            // Full output, scrollable (previously only the first line was shown).
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 160.dp)
                    .clip(RoundedCornerShape(CornerMedium))
                    .background(MaterialTheme.colorScheme.background)
                    .verticalScroll(rememberScrollState())
                    .padding(6.dp),
            ) {
                Text(
                    text = result.combinedOutput.ifBlank { "(no output)" },
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Right wing: Workspace | Alerts | Metrics
// ---------------------------------------------------------------------------------------------

@Composable
fun RightWingPanel(
    nav: PanelNavState,
    onNavChange: (PanelNavState) -> Unit,
    dashboardViewModel: DashboardViewModel,
    workspaceViewModel: WorkspaceViewModel,
    onOpenDockerConsole: (Long, String, String, String) -> Unit,
    modifier: Modifier = Modifier,
    monitoringViewModel: MonitoringViewModel? = null,
    onOpenHostTerminal: (TermixHost) -> Unit = {},
    /** Opens the single Alerts view (dock button target). Callers own the overlay, so the default does nothing. */
    onOpenAlerts: () -> Unit = {},
) {
    // No tab row any more: Alerts has exactly one entry point (the dock) and Metrics lives inside Workspace.
    Box(modifier = modifier.fillMaxSize()) {
        when (nav.rightTab) {
            RightTab.ALERTS -> AlertsTab(
                dashboardViewModel = dashboardViewModel,
                monitoringViewModel = monitoringViewModel,
                onOpenHostTerminal = onOpenHostTerminal,
            )
            else -> WorkspaceOverviewPanel(
                dashboardViewModel = dashboardViewModel,
                workspaceViewModel = workspaceViewModel,
                onOpenAlerts = onOpenAlerts,
                onOpenDockerConsole = onOpenDockerConsole,
                monitoringViewModel = monitoringViewModel,
            )
        }
    }
}

/**
 * Shared host chip row: status dot, filter/search, CPU/RAM mini bars (unless [compact]) and a Wake-on-LAN
 * button on every chip. Also shows the WOL result banner. Used wherever hosts are listed.
 */
@Composable
fun HostPicker(
    dashboardViewModel: DashboardViewModel,
    selectedId: Long?,
    onSelect: (TermixHost) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    hostUpByKey: Map<String, Boolean> = emptyMap(),
) {
    val hostsList by dashboardViewModel.uiState.collectSliceWithLifecycle { it.hosts }
    val healthSummary by dashboardViewModel.uiState.collectSliceWithLifecycle { it.healthSummary }
    val wolStatus by dashboardViewModel.uiState.collectSliceWithLifecycle { it.wolStatus }
    // Compact host picker (stream launch card) hides mini bars, so do not subscribe to liveMetrics ticks there.
    val liveMetrics: Map<Long, LiveHostMetrics> = if (!compact) {
        dashboardViewModel.uiState.collectSliceWithLifecycle { it.liveMetrics }.value
    } else {
        emptyMap()
    }
    var query by remember { mutableStateOf("") }
    var searchOpen by remember { mutableStateOf(false) }
    val hosts = remember(hostsList, query) { filterHosts(hostsList, query) }

    Column(modifier = modifier.fillMaxWidth()) {
        if (searchOpen) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Filter hosts") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(CornerMedium),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = { searchOpen = !searchOpen; if (!searchOpen) query = "" },
                modifier = Modifier.size(DockTouchTarget),
            ) {
                Icon(Icons.Default.Search, contentDescription = "Filter hosts", modifier = Modifier.size(18.dp))
            }
            LazyRow(
                modifier = Modifier.weight(1f),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(end = 8.dp, top = 4.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(hosts, key = { it.id }) { host ->
                    val status = resolveHostStatus(host, healthSummary, hostUpByKey)
                    val dotColor = when (status) {
                        HostStatus.ONLINE -> EmeraldAccent
                        HostStatus.DEGRADED, HostStatus.SLEEPING -> AmberAccent
                        HostStatus.OFFLINE -> RoseError
                        HostStatus.UNKNOWN -> MaterialTheme.colorScheme.outline
                    }
                    val metrics = liveMetrics[host.id]
                    // Wake sits beside the chip (not nested inside it) so a pinch cannot hit the wrong control.
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        HelixFilterChip(
                            selected = host.id == selectedId,
                            onClick = { onSelect(host) },
                            leadingIcon = { Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(dotColor)) },
                            label = {
                                Column {
                                    Text(host.displayName, maxLines = 1)
                                    if (!compact && metrics != null) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            MiniBar(metrics.cpuPercent, CyanPrimary)
                                            MiniBar(metrics.memoryPercent, EmeraldAccent)
                                        }
                                    }
                                }
                            },
                        )
                        // Wake only appears on hosts that are down, in a neutral tone: amber reads as a warning.
                        if (showWakeBolt(status)) {
                            IconButton(onClick = { dashboardViewModel.wakeHost(host) }, modifier = Modifier.size(DockTouchTarget)) {
                                Icon(
                                    Icons.Default.FlashOn,
                                    contentDescription = "Wake ${host.displayName}",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
        wolStatus?.let {
            WolStatusBanner(status = it, onDismiss = dashboardViewModel::clearWolStatus)
        }
    }
}

/** Case-insensitive host filter over name, address, hostname and tags (same fields as main's host list). */
internal fun filterHosts(hosts: List<TermixHost>, query: String): List<TermixHost> =
    if (query.isBlank()) hosts else hosts.filter { host ->
        host.name.contains(query, ignoreCase = true) ||
            host.ip.contains(query, ignoreCase = true) ||
            host.hostname?.contains(query, ignoreCase = true) == true ||
            host.tags.any { it.contains(query, ignoreCase = true) }
    }

@Composable
private fun MiniBar(percent: Double?, color: androidx.compose.ui.graphics.Color) {
    val fraction = ((percent ?: 0.0) / 100.0).coerceIn(0.0, 1.0).toFloat()
    androidx.compose.material3.LinearProgressIndicator(
        progress = { fraction },
        modifier = Modifier.width(28.dp).height(3.dp).clip(ShapeFull),
        color = if (fraction > 0.85f) RoseError else color,
        trackColor = MaterialTheme.colorScheme.surfaceVariant,
    )
}

/** Compact host detail (address, OS, status, profile notes) for the selected host. */
@Composable
private fun HostInfoCard(host: TermixHost, dashboardUiState: DashboardUiState, hostUpByKey: Map<String, Boolean>) {
    val status = resolveHostStatus(host, dashboardUiState.healthSummary, hostUpByKey)
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(CornerMedium),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(host.displayName, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = CyanPrimary)
            Text(
                "${host.displayAddress}:${host.port} - ${host.os ?: host.distro ?: "Linux"} - ${status.name.lowercase()}",
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            host.effectiveHomelabProfile?.let { profile ->
                Text(profile.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun WorkspaceTab(
    dashboardViewModel: DashboardViewModel,
    dashboardUiState: DashboardUiState,
    workspaceViewModel: WorkspaceViewModel,
    workspaceUiState: WorkspaceUiState,
    onOpenDockerConsole: (Long, String, String, String) -> Unit,
    monitoringUiState: MonitoringUiState = MonitoringUiState(),
) {
    val hosts = dashboardUiState.hosts
    // ONE selected host (the dashboard's) drives Workspace, Metrics, snippets fallback and the tree.
    val selectedId = dashboardUiState.selectedHost?.id
    LaunchedEffect(selectedId, workspaceUiState.selectedHostId) {
        PanelNavState.workspaceHostToSync(selectedId, workspaceUiState.selectedHostId)?.let {
            workspaceViewModel.selectHost(it)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        HostPicker(
            dashboardViewModel = dashboardViewModel,
            selectedId = selectedId,
            onSelect = { dashboardViewModel.selectHost(it.id) },
            hostUpByKey = monitoringUiState.snapshot.hostUpByKey,
        )
        WorkspaceTreeScreen(
            viewModel = workspaceViewModel,
            uiState = workspaceUiState,
            hosts = hosts,
            onOpenDockerConsole = onOpenDockerConsole,
            showHostPicker = false,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
internal fun MetricsTab(
    dashboardViewModel: DashboardViewModel,
    monitoringViewModel: MonitoringViewModel? = null,
    showHostPicker: Boolean = true,
) {
    val dashboardUiState by dashboardViewModel.uiState.collectAsStateWithLifecycle()
    val monitoringUiState = monitoringViewModel?.uiState?.collectAsStateWithLifecycle()?.value ?: MonitoringUiState()
    val host = dashboardUiState.selectedHost
    val metrics = dashboardUiState.selectedHostMetrics
    val promMetrics = host?.let { monitoringUiState.metricsForHost(it) }
    val currentHosts by rememberUpdatedState(dashboardUiState.hosts)
    val currentWol by rememberUpdatedState(dashboardUiState.wolDevices)

    Column(modifier = Modifier.fillMaxSize()) {
        if (showHostPicker) HostPicker(
            dashboardViewModel = dashboardViewModel,
            selectedId = host?.id,
            onSelect = { dashboardViewModel.selectHost(it.id) },
            hostUpByKey = monitoringUiState.snapshot.hostUpByKey,
        )
        if (host == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No hosts available", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            return@Column
        }

        LaunchedEffect(host.id) {
            var tick = 0
            while (true) {
                dashboardViewModel.refreshMetricsForHost(host.id)
                if (tick % 3 == 0 && currentHosts.isNotEmpty()) {
                    monitoringViewModel?.refresh(currentHosts, currentWol)
                }
                tick++
                delay(10_000L)
            }
        }

        val cpuPct = metrics?.cpuPercent ?: promMetrics?.cpuPercent
        val memPct = metrics?.memoryPercent ?: promMetrics?.memoryPercent
        val memUsed = metrics?.memoryUsedBytes ?: promMetrics?.memoryUsedBytes
        val diskPct = metrics?.diskPercent ?: promMetrics?.diskPercent
        val diskUsed = metrics?.diskUsedBytes ?: promMetrics?.diskUsedBytes
        val netRx = metrics?.networkRxBytesPerSec ?: promMetrics?.networkRxBytesPerSec
        val netTx = metrics?.networkTxBytesPerSec ?: promMetrics?.networkTxBytesPerSec

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            HostInfoCard(host = host, dashboardUiState = dashboardUiState, hostUpByKey = monitoringUiState.snapshot.hostUpByKey)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricGaugeCard(
                    title = "CPU",
                    value = cpuPct?.let { "${it.toInt()}%" } ?: "N/A",
                    subtitle = metrics?.cpuCores?.let { "$it cores" } ?: "Load",
                    progress = (cpuPct ?: 0.0) / 100.0,
                    accentColor = CyanPrimary,
                    modifier = Modifier.weight(1f),
                )
                MetricGaugeCard(
                    title = "Memory",
                    value = memPct?.let { "${it.toInt()}%" } ?: "N/A",
                    subtitle = memUsed?.let { "${it / (1024L * 1024 * 1024)} GB" } ?: "RAM",
                    progress = (memPct ?: 0.0) / 100.0,
                    accentColor = EmeraldAccent,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricGaugeCard(
                    title = "Disk",
                    value = diskPct?.let { "${it.toInt()}%" } ?: "N/A",
                    subtitle = diskUsed?.let { "${it / (1024L * 1024 * 1024)} GB" } ?: "Storage",
                    progress = (diskPct ?: 0.0) / 100.0,
                    accentColor = AmberAccent,
                    modifier = Modifier.weight(1f),
                )
                MetricGaugeCard(
                    title = "Network",
                    value = netRx?.let { "${it / 1024} KB/s" } ?: "N/A",
                    subtitle = netTx?.let { "Tx: ${it / 1024} KB/s" } ?: "Rx / Tx",
                    progress = null,
                    accentColor = CyanPrimary,
                    modifier = Modifier.weight(1f),
                )
            }
            PrometheusHostMetricsSection(
                host = host,
                metrics = promMetrics,
                mergedLiveMetrics = metrics,
            )
            if (metrics == null && promMetrics == null) {
                Text(
                    "Waiting for live metrics from ${host.displayName}...",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!metrics?.topProcesses.isNullOrEmpty()) {
                Text("Top processes", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold))
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(CornerMedium),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        metrics.topProcesses.take(5).forEach { proc ->
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(
                                    text = proc.name.ifBlank { proc.command ?: "process" },
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "CPU ${proc.cpuPercent?.toInt() ?: 0}% / RAM ${proc.memoryPercent?.toInt() ?: 0}%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AlertsTab(
    dashboardViewModel: DashboardViewModel,
    monitoringViewModel: MonitoringViewModel?,
    onOpenHostTerminal: (TermixHost) -> Unit,
) {
    val hosts by dashboardViewModel.uiState.collectSliceWithLifecycle { it.hosts }
    val wolDevices by dashboardViewModel.uiState.collectSliceWithLifecycle { it.wolDevices }
    val monitoringUiState = monitoringViewModel?.uiState?.collectAsStateWithLifecycle()?.value ?: MonitoringUiState()
    AlertsFeedPanel(
        uiState = monitoringUiState,
        hosts = hosts,
        onSelectFilter = { source -> monitoringViewModel?.selectSourceFilter(source) },
        onRefresh = {
            if (monitoringViewModel != null && hosts.isNotEmpty()) {
                monitoringViewModel.refresh(hosts, wolDevices)
            } else {
                dashboardViewModel.refreshHomelabData()
            }
        },
        onOpenHostTerminal = onOpenHostTerminal,
        modifier = Modifier.fillMaxSize(),
    )
}

/** Unused-height helper kept private to avoid import churn in callers. */
@Composable
internal fun PanelDivider() {
    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)))
}
