@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.workspace

import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.LiveHostMetrics
import com.onyxlens.helix.core.model.SftpEntry
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.ui.cockpit.DockTouchTarget
import com.onyxlens.helix.ui.parts.HelixTabs
import com.onyxlens.helix.ui.state.DashboardUiState
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.METRIC_HISTORY
import com.onyxlens.helix.ui.state.WorkspaceUiState
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.state.dockerEmptyStateMessage
import com.onyxlens.helix.ui.theme.CornerLarge
import com.onyxlens.helix.ui.theme.CornerMedium
import com.onyxlens.helix.ui.theme.CornerSmall
import com.onyxlens.helix.ui.theme.HelixAction
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixControl
import com.onyxlens.helix.ui.theme.HelixError
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import com.onyxlens.helix.ui.theme.HelixTextStrong
import com.onyxlens.helix.ui.theme.HelixTile
import com.onyxlens.helix.ui.theme.HelixEdge
import com.onyxlens.helix.ui.theme.HelixItemColors
import com.onyxlens.helix.ui.theme.helixItem
import com.onyxlens.helix.ui.theme.rememberReducedMotion
import kotlinx.coroutines.delay

/** How long a PC gets to wake before the button can be pressed again. */
private const val WAKE_WAIT_MS = 90_000L
private const val WAKE_CHECK_MS = 5_000L
private const val BUSIEST = 5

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
    val loading = !loaded || workspace.isLoading
    // The first load of a host that was asleep found nothing, so it is asked again once it is up.
    var wasDown by remember(host.id) { mutableStateOf(false) }
    LaunchedEffect(host.id, status) {
        if (wasDown && !status.isDown()) workspaceViewModel.refresh()
        wasDown = status.isDown()
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        HostHeader(host, uptimeLabel(metrics?.uptimeSeconds).takeIf { !down }, links, down)
        if (down) {
            HostDown(host, status, dashboard, dashboardViewModel)
            return@Column
        }
        val tab = state.tab ?: if (groups.isEmpty() && !loading && workspace.errorMessage == null) HostTab.FILES else HostTab.STACKS
        LazyColumn(
            state = state.list,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item(key = "meters") { Meters(metrics) }
            item(key = "tabs") {
                HelixTabs(
                    labels = HostTab.entries.map { it.title },
                    selectedIndex = tab.ordinal,
                    onSelect = { state.tab = HostTab.entries[it] },
                )
            }
            when (tab) {
                HostTab.STACKS -> when {
                    groups.isNotEmpty() -> stacks(host, groups, workspace, state, workspaceViewModel, links)
                    loading -> item(key = "loading") { LoadingRows() }
                    else -> item(key = "empty") { Quiet(dockerEmptyStateMessage(workspace.errorMessage), workspace.errorMessage != null) }
                }
                HostTab.FILES -> files(workspace.takeIf { loaded }, workspaceViewModel)
                HostTab.METRICS -> metrics(metrics, dashboard.metricHistory[host.id].orEmpty())
            }
        }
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
        links.stream?.takeIf { canStreamFrom(host) }?.let { TileIconButton(HelixIcons.Screen, "Stream this PC") { it(host) } }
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
    val canWake = host.macAddress != null || host.effectiveHomelabProfile?.wolMacAddress != null ||
        dashboard.wolDevices.any { it.hostId == host.id }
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
        if (canWake) {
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
        if (!waking && refused != null) Quiet(refused.message?.takeIf { it.isNotBlank() } ?: "The wake call failed.", error = true)
    }
}

@Composable
private fun Meters(metrics: LiveHostMetrics?) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Meter("CPU", metrics?.cpuPercent, Modifier.weight(1f))
        Meter("Memory", metrics?.memoryPercent, Modifier.weight(1f))
        Meter("Disk", metrics?.diskPercent, Modifier.weight(1f))
    }
}

@Composable
private fun Meter(label: String, value: Double?, modifier: Modifier) {
    Column(modifier = modifier.semantics(mergeDescendants = true) {}) {
        if (value == null) {
            // As tall as the number, so that nothing moves when it arrives.
            Box(modifier = Modifier.height(40.dp), contentAlignment = Alignment.CenterStart) { Placeholder(56.dp) }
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

/** A bar where text is about to be. */
@Composable
private fun Placeholder(width: Dp) {
    val pulse = if (rememberReducedMotion()) {
        null
    } else {
        rememberInfiniteTransition(label = "wait").animateFloat(
            initialValue = 0.35f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(durationMillis = 1200), RepeatMode.Reverse),
            label = "wait",
        )
    }
    Box(
        modifier = Modifier
            .size(width, 12.dp)
            .graphicsLayer { alpha = pulse?.value ?: 1f }
            .background(HelixControl, RoundedCornerShape(CornerSmall / 2)),
    )
}

@Composable
private fun LoadingRows() {
    Column(
        modifier = Modifier.semantics { contentDescription = "Loading" },
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        listOf(150.dp, 118.dp, 92.dp, 64.dp).forEach { width ->
            Row(
                modifier = Modifier.fillMaxWidth().height(56.dp).tile().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) { Placeholder(width) }
        }
    }
}

// Files

private fun LazyListScope.files(workspace: WorkspaceUiState?, viewModel: WorkspaceViewModel) {
    if (workspace == null) return
    item(key = "path") {
        val atRoot = workspace.sftpCurrentPath.trimEnd('/').isEmpty()
        Row(
            modifier = Modifier.heightIn(min = DockTouchTarget),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IconButton(
                onClick = { viewModel.browseDirectory(parentPath(workspace.sftpCurrentPath)) },
                enabled = !atRoot,
                modifier = Modifier.size(DockTouchTarget),
            ) { Icon(HelixIcons.ArrowUp, contentDescription = "Up one folder", modifier = Modifier.size(20.dp)) }
            Text(
                workspace.sftpCurrentPath,
                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                color = HelixTextStrong,
                maxLines = 1,
                overflow = TextOverflow.StartEllipsis,
            )
        }
    }
    val error = workspace.filesError
    when {
        error != null -> item(key = "files-error") { Quiet("Could not open the folder. $error", error = true) }
        workspace.sftpEntries.isEmpty() && workspace.isLoading -> item(key = "files-loading") { LoadingRows() }
        workspace.sftpEntries.isEmpty() -> item(key = "files-empty") { Quiet("This folder is empty.") }
    }
    items(workspace.sftpEntries, key = { "file-" + it.path }) { entry ->
        FileRow(entry) { if (entry.isDirectory) viewModel.browseDirectory(entry.path) else viewModel.openFile(entry) }
    }
}

@Composable
private fun FileRow(entry: SftpEntry, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .tile()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            if (entry.isDirectory) HelixIcons.Folder else HelixIcons.File,
            contentDescription = if (entry.isDirectory) "Folder" else "File",
            tint = HelixTextSecondary,
            modifier = Modifier.size(20.dp),
        )
        Text(
            entry.name,
            style = MaterialTheme.typography.titleMedium,
            color = HelixText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        modifiedLabel(entry.modifiedEpochMs, System.currentTimeMillis())?.let { Quiet(it) }
    }
}

// Metrics

private fun LazyListScope.metrics(now: LiveHostMetrics?, history: List<LiveHostMetrics>) {
    if (now == null) {
        item(key = "metrics-empty") { Quiet("Waiting for the first numbers from this host.") }
        return
    }
    item(key = "graphs") {
        Column(modifier = Modifier.fillMaxWidth().tile().padding(horizontal = 16.dp, vertical = 4.dp)) {
            PercentGraph("CPU", history.map { it.cpuPercent })
            PercentGraph("Memory", history.map { it.memoryPercent })
            PercentGraph("Disk", history.map { it.diskPercent })
            if (now.gpus.isNotEmpty()) PercentGraph("Graphics", history.map { it.gpus.firstOrNull()?.utilizationPercent })
            NetworkGraph(now, history)
        }
    }
    val busiest = now.topProcesses.sortedByDescending { it.cpuPercent ?: 0.0 }.take(BUSIEST)
    if (busiest.isEmpty()) return
    item(key = "busiest-title") { Quiet("Busiest right now") }
    item(key = "busiest") {
        Column(modifier = Modifier.fillMaxWidth().tile()) {
            busiest.forEach { process ->
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        process.name.ifBlank { process.command ?: "Unnamed process" },
                        style = MaterialTheme.typography.bodyLarge,
                        color = HelixText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    ProcessShare(process.cpuPercent, "CPU", 72.dp)
                    ProcessShare(process.memoryPercent, "memory", 96.dp)
                }
            }
        }
    }
}

@Composable
private fun ProcessShare(value: Double?, label: String, width: Dp) {
    Text(
        value?.let { "${percent(it)} $label" }.orEmpty(),
        style = MaterialTheme.typography.bodyMedium,
        color = HelixTextSecondary,
        textAlign = TextAlign.End,
        maxLines = 1,
        modifier = Modifier.width(width),
    )
}

@Composable
private fun PercentGraph(label: String, values: List<Double?>) {
    val now = values.lastOrNull()
    Graph(label, now?.let(::percent) ?: "No data", values.map { it?.div(100.0) }, if ((now ?: 0.0) > HIGH_PERCENT) HelixError else HelixAction)
}

@Composable
private fun NetworkGraph(now: LiveHostMetrics, history: List<LiveHostMetrics>) {
    val totals = history.map { sample ->
        val parts = listOfNotNull(sample.networkRxBytesPerSec, sample.networkTxBytesPerSec)
        if (parts.isEmpty()) null else parts.sum().toDouble()
    }
    // Traffic has no upper limit to measure against, so the busiest moment on the graph is the top.
    val top = totals.filterNotNull().maxOrNull()?.coerceAtLeast(1.0) ?: 1.0
    val text = listOfNotNull(
        rateLabel(now.networkRxBytesPerSec)?.let { "$it in" },
        rateLabel(now.networkTxBytesPerSec)?.let { "$it out" },
    ).joinToString(", ").ifEmpty { "No data" }
    Graph("Network", text, totals.map { it?.div(top) }, HelixAction)
}

/** [values] run from 0 to 1, oldest first. The newest sits at the right edge, so a short history grows from there. */
@Composable
private fun Graph(label: String, value: String, values: List<Double?>, color: Color) {
    Column(
        modifier = Modifier.fillMaxWidth().height(88.dp).semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Quiet(label)
            Quiet(value)
        }
        Canvas(modifier = Modifier.fillMaxWidth().height(48.dp)) {
            val stroke = 2.dp.toPx()
            val step = size.width / (METRIC_HISTORY - 1)
            val points = values.mapIndexedNotNull { index, share ->
                share?.let {
                    val y = (size.height - stroke) * (1f - it.coerceIn(0.0, 1.0).toFloat()) + stroke / 2
                    Offset(size.width - (values.lastIndex - index) * step, y)
                }
            }
            if (points.isEmpty()) return@Canvas
            if (points.size == 1) {
                drawCircle(color, radius = stroke, center = points.single().copy(x = size.width - stroke))
                return@Canvas
            }
            val path = Path().apply {
                moveTo(points.first().x, points.first().y)
                points.drop(1).forEach { lineTo(it.x, it.y) }
            }
            drawPath(path, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
