@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.workspace

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.LiveHostMetrics
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.ui.cockpit.DockTouchTarget
import com.onyxlens.helix.ui.parts.HelixTabs
import com.onyxlens.helix.ui.state.DashboardUiState
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.WorkspaceUiState
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.state.dockerEmptyStateMessage
import com.onyxlens.helix.ui.stream.canWake
import com.onyxlens.helix.ui.theme.CornerLarge
import com.onyxlens.helix.ui.theme.CornerMedium
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonSize
import com.onyxlens.helix.ui.theme.HelixButtonVariant
import com.onyxlens.helix.ui.theme.HelixError
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import com.onyxlens.helix.ui.theme.HelixTile
import com.onyxlens.helix.ui.theme.HelixEdge
import com.onyxlens.helix.ui.theme.HelixItemColors
import com.onyxlens.helix.ui.theme.helixItem
import kotlinx.coroutines.delay

/** How long a PC gets to wake before the button can be pressed again. */
private const val WAKE_WAIT_MS = 90_000L
private const val WAKE_CHECK_MS = 5_000L
internal val TileShape = RoundedCornerShape(CornerLarge)
private val TileColors = HelixItemColors(HelixTile, HelixText, HelixTextSecondary, HelixEdge.Tile)

/** The fill and edge of a tile. */
internal fun Modifier.tile(): Modifier = helixItem(TileColors, TileShape)

@Composable
internal fun HostDetail(
    host: TermixHost,
    status: HostStatus,
    dashboard: DashboardUiState,
    workspace: WorkspaceUiState,
    state: HostDetailState,
    dashboardViewModel: DashboardViewModel,
    workspaceViewModel: WorkspaceViewModel,
    links: WorkspaceLinks,
) {
    // The lists follow the dashboard's selection one step later. Until then they are another host's.
    val loaded = workspace.selectedHostId == host.id
    val groups = if (loaded) stackGroups(workspace.stacks, workspace.containers) else emptyList()
    // Monitoring can be wrong about a host. Containers that did load are the better witness.
    val down = status.isDown() && groups.isEmpty()
    val metrics = dashboard.liveMetrics[host.id]
    val answered = host.id in dashboard.metricsAnswered
    val loading = !loaded || workspace.isLoading
    RefreshOnceAwake(host.id, status, workspaceViewModel)

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        HostHeader(host, uptimeLabel(metrics?.uptimeSeconds).takeIf { !down }, links, down)
        if (down) {
            HostDown(host, status, dashboard, dashboardViewModel)
            return@Column
        }
        val nothingHere = groups.isEmpty() && !loading && workspace.errorMessage == null
        val tab = state.tab ?: if (nothingHere) HostTab.FILES else HostTab.STACKS
        LazyColumn(
            state = state.list,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item(key = "meters") { Meters(metrics, answered) }
            item(key = "tabs") {
                HelixTabs(
                    labels = HostTab.entries.map { it.title },
                    selectedIndex = tab.ordinal,
                    onSelect = { state.tab = HostTab.entries[it] },
                )
            }
            when (tab) {
                HostTab.STACKS ->
                    if (groups.isEmpty()) {
                        noStacks(loading, workspace.errorMessage, workspaceViewModel::refresh)
                    } else {
                        stacks(host, groups, workspace, state, workspaceViewModel, links)
                    }
                HostTab.FILES -> files(workspace.takeIf { loaded }, workspaceViewModel)
                HostTab.METRICS -> metrics(metrics, dashboard.metricHistory[host.id].orEmpty(), answered)
            }
        }
    }
}

/** The first load of a host that was asleep found nothing, so it is asked again once it is up. */
@Composable
private fun RefreshOnceAwake(hostId: Long, status: HostStatus, viewModel: WorkspaceViewModel) {
    var wasDown by remember(hostId) { mutableStateOf(false) }
    LaunchedEffect(hostId, status) {
        if (wasDown && !status.isDown()) viewModel.refresh()
        wasDown = status.isDown()
    }
}

private fun LazyListScope.noStacks(loading: Boolean, error: String?, onRetry: () -> Unit) = item(key = "no-stacks") {
    val text = dockerEmptyStateMessage(error)
    when {
        loading -> LoadingRows()
        error != null -> LoadFailed(text, onRetry)
        else -> Quiet(text)
    }
}

@Composable
internal fun LoadFailed(text: String, onRetry: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Quiet(text, error = true)
        HelixButton("Try again", onRetry, variant = HelixButtonVariant.Secondary)
    }
}

@Composable
private fun HostHeader(host: TermixHost, subtitle: String?, links: WorkspaceLinks, down: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = DockTouchTarget),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                host.displayName,
                style = MaterialTheme.typography.headlineSmall,
                color = HelixText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            if (subtitle != null) Quiet(subtitle)
        }
        if (down) return@Row
        links.stream?.takeIf { canStreamFrom(host) }?.let {
            TileIconButton(HelixIcons.Screen, "Stream this PC") { it(host) }
        }
        links.openDesktop?.takeIf { host.offersDesktop }?.let {
            HelixButton(
                label = "Open desktop",
                onClick = { it(host) },
                variant = HelixButtonVariant.Secondary,
                size = HelixButtonSize.Medium,
                icon = HelixIcons.Desktop,
            )
        }
        links.openTerminal?.takeIf { host.enableTerminal }?.let {
            TileIconButton(HelixIcons.Terminal, "Open a terminal here") { it(host) }
        }
    }
}

@Composable
private fun TileIconButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        shape = RoundedCornerShape(CornerMedium),
        modifier = Modifier.size(DockTouchTarget).helixItem(TileColors, RoundedCornerShape(CornerMedium)),
    ) {
        Icon(icon, contentDescription = description, tint = HelixText, modifier = Modifier.size(20.dp))
    }
}

@Composable
internal fun Quiet(text: String, error: Boolean = false) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = if (error) HelixError else HelixTextSecondary)
}

@Composable
private fun HostDown(
    host: TermixHost,
    status: HostStatus,
    dashboard: DashboardUiState,
    dashboardViewModel: DashboardViewModel,
) {
    var waking by remember(host.id) { mutableStateOf(false) }
    val wakes = canWake(host, dashboard.wolDevices)
    val refused = dashboard.wolStatus?.takeIf { !it.success && (it.hostId == null || it.hostId == host.id) }
    LaunchedEffect(waking, refused) {
        if (refused != null) waking = false
        if (!waking) return@LaunchedEffect
        repeat((WAKE_WAIT_MS / WAKE_CHECK_MS).toInt()) {
            delay(WAKE_CHECK_MS)
            dashboardViewModel.refreshHostStatus()
        }
        waking = false
    }
    Column(
        modifier = Modifier.fillMaxSize().padding(bottom = 64.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        val word = if (status == HostStatus.SLEEPING) "Asleep" else "Offline"
        Text(word, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Normal), color = HelixText)
        if (wakes) {
            HelixButton(
                label = if (waking) "Waking" else "Wake",
                onClick = {
                    waking = true
                    dashboardViewModel.wakeHost(host)
                },
                pending = waking,
            )
        } else {
            Quiet("Helix has no way to wake this host. Turn it on, and it shows up here.")
        }
        if (!waking && refused != null) {
            Quiet(refused.message?.takeIf { it.isNotBlank() } ?: "The wake call failed.", error = true)
        }
    }
}

@Composable
private fun Meters(metrics: LiveHostMetrics?, answered: Boolean) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Meter("CPU", metrics?.cpuPercent, answered, Modifier.weight(1f))
        Meter("Memory", metrics?.memoryPercent, answered, Modifier.weight(1f))
        Meter("Disk", metrics?.diskPercent, answered, Modifier.weight(1f))
    }
}

@Composable
private fun Meter(label: String, value: Double?, answered: Boolean, modifier: Modifier) {
    Column(modifier = modifier.semantics(mergeDescendants = true) {}) {
        if (value == null) {
            // As tall as the number, so that nothing moves when it arrives.
            Box(modifier = Modifier.height(40.dp), contentAlignment = Alignment.CenterStart) {
                if (answered) Quiet("No data") else Placeholder(56.dp)
            }
        } else {
            Text(
                percent(value),
                style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Medium),
                color = if (value > HIGH_PERCENT) HelixError else HelixText,
                maxLines = 1,
            )
        }
        Quiet(label)
    }
}
