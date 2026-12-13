package com.onyxlens.helix.ui.cockpit

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onyxlens.helix.core.model.AlertSeverity
import com.onyxlens.helix.core.model.DockerContainer
import com.onyxlens.helix.core.model.DockerStack
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.ui.dashboard.WolStatusBanner
import com.onyxlens.helix.ui.panels.MetricsTab
import com.onyxlens.helix.ui.panels.PanelNavState
import com.onyxlens.helix.ui.panels.filterHosts
import com.onyxlens.helix.ui.resolveHostStatus
import com.onyxlens.helix.ui.state.dockerEmptyStateMessage
import com.onyxlens.helix.ui.state.DashboardUiState
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.MonitoringUiState
import com.onyxlens.helix.ui.state.MonitoringViewModel
import com.onyxlens.helix.ui.state.WorkspaceUiState
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.theme.AmberAccent
import com.onyxlens.helix.ui.theme.CyanPrimary
import com.onyxlens.helix.ui.theme.EmeraldAccent
import com.onyxlens.helix.ui.theme.RoseError
import com.onyxlens.helix.ui.theme.ShapeFull
import com.onyxlens.helix.ui.workspace.DockerContainerRow
import com.onyxlens.helix.ui.workspace.SftpFileManagerPanel
import com.onyxlens.helix.ui.workspace.WorkspaceDialogs

private enum class WorkspaceView(val title: String) { STACKS("Stacks"), FILES("Files"), METRICS("Metrics") }

/**
 * Redesigned Workspace panel: header + search, a 3-column host grid, a "Needs attention" list that points at
 * the single Alerts view, and one collapsed row per Docker stack for the selected host.
 */
@Composable
fun WorkspaceOverviewPanel(
    dashboardViewModel: DashboardViewModel,
    workspaceViewModel: WorkspaceViewModel,
    onOpenAlerts: () -> Unit,
    onOpenDockerConsole: (Long, String, String, String) -> Unit,
    modifier: Modifier = Modifier,
    monitoringViewModel: MonitoringViewModel? = null,
) {
    val dashboardUiState by dashboardViewModel.uiState.collectAsStateWithLifecycle()
    val workspaceUiState by workspaceViewModel.uiState.collectAsStateWithLifecycle()
    val monitoringUiState = monitoringViewModel?.uiState?.collectAsStateWithLifecycle()?.value ?: MonitoringUiState()
    val selectedId = dashboardUiState.selectedHost?.id
    LaunchedEffect(selectedId, workspaceUiState.selectedHostId) {
        PanelNavState.workspaceHostToSync(selectedId, workspaceUiState.selectedHostId)?.let {
            workspaceViewModel.selectHost(it)
        }
    }

    var query by rememberSaveable { mutableStateOf("") }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var viewOrdinal by rememberSaveable { mutableIntStateOf(0) }
    var expanded by rememberSaveable { mutableStateOf(listOf<String>()) }
    val view = WorkspaceView.entries[viewOrdinal.coerceIn(0, WorkspaceView.entries.lastIndex)]
    val hostUpByKey = monitoringUiState.snapshot.hostUpByKey
    val hosts = remember(dashboardUiState.hosts, query) { filterHosts(dashboardUiState.hosts, query) }
    val selectedHost = dashboardUiState.selectedHost
    val attention = remember(monitoringUiState.snapshot.alerts) { buildAttention(monitoringUiState.snapshot.alerts) }

    Column(modifier = modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                "Workspace",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = { searchOpen = !searchOpen; if (!searchOpen) query = "" },
                modifier = Modifier.size(DockTouchTarget),
            ) {
                Icon(Icons.Default.Search, contentDescription = "Search hosts")
            }
        }
        if (searchOpen) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Filter hosts") },
                singleLine = true,
                shape = RoundedCornerShape(PanelCorner),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // One Stacks/Files/Metrics toggle, always directly under the header.
        ViewToggle(view) { viewOrdinal = it.ordinal }

        if (view == WorkspaceView.METRICS) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                MetricsTab(
                    dashboardViewModel = dashboardViewModel,
                    monitoringViewModel = monitoringViewModel,
                    showHostPicker = false,
                )
            }
        } else {
            // Adaptive host grid: as many ~160dp cards as fit, so names are not cut off on a phone in portrait.
            BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val columns = (((maxWidth - 28.dp + 8.dp) / (HOST_CARD_MIN_WIDTH + 8.dp)).toInt()).coerceAtLeast(1)
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                dashboardUiState.wolStatus?.let { wol ->
                    item(key = "wol") { WolStatusBanner(status = wol, onDismiss = { dashboardViewModel.clearWolStatus() }) }
                }
                items(hosts.chunked(columns), key = { row -> "hosts-" + row.joinToString("-") { it.id.toString() } }) { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        row.forEach { host ->
                            val status = resolveHostStatus(host, dashboardUiState.healthSummary, hostUpByKey)
                            val live = dashboardUiState.liveMetrics[host.id]
                            val prom = monitoringUiState.metricsForHost(host)
                            val cpu = live?.cpuPercent ?: prom?.cpuPercent
                            val mem = live?.memoryPercent ?: prom?.memoryPercent
                            val wol = host.effectiveHomelabProfile?.wolMacAddress != null ||
                                dashboardUiState.wolDevices.any { it.hostId == host.id }
                            HostCard(
                                host = host,
                                status = status,
                                statusLine = hostStatusLine(status, cpu, wol),
                                usage = hostUsageFraction(cpu, mem),
                                selected = host.id == selectedId,
                                canWake = wol && (status == HostStatus.SLEEPING || status == HostStatus.OFFLINE),
                                onSelect = { dashboardViewModel.selectHost(host.id) },
                                onWake = { dashboardViewModel.wakeHost(host) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        repeat(columns - row.size) { Box(modifier = Modifier.weight(1f)) }
                    }
                }

                item(key = "attention-header") {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        SectionLabel("Needs attention", modifier = Modifier.weight(1f))
                        IconButton(
                            onClick = {
                                dashboardViewModel.refreshHomelabData()
                                monitoringViewModel?.refresh(dashboardUiState.hosts, dashboardUiState.wolDevices)
                            },
                            modifier = Modifier.size(DockTouchTarget),
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = "Refresh homelab", modifier = Modifier.size(20.dp))
                        }
                    }
                }
                if (attention.isEmpty()) {
                    item(key = "attention-clear") {
                        Text("All clear", color = EmeraldAccent, style = MaterialTheme.typography.bodyMedium)
                    }
                } else {
                    items(attention, key = { "att-" + it.id }) { AttentionRow(it, onOpenAlerts) }
                }
                item(key = "attention-all") {
                    TextButton(onClick = onOpenAlerts, modifier = Modifier.height(DockTouchTarget)) {
                        Text("All ${monitoringUiState.activeAlertCount} alerts", color = CyanPrimary)
                    }
                }

                item(key = "stacks-header") {
                    SectionLabel(selectedHost?.displayName ?: "No host")
                }
                if (view == WorkspaceView.FILES) {
                    item(key = "files") {
                        Box(modifier = Modifier.fillMaxWidth().height(420.dp)) {
                            SftpFileManagerPanel(
                                currentPath = workspaceUiState.sftpCurrentPath,
                                entries = workspaceUiState.sftpEntries,
                                onBrowse = { workspaceViewModel.browseDirectory(it) },
                                onOpenFile = { workspaceViewModel.openFile(it) },
                            )
                        }
                    }
                } else {
                    val standalone = workspaceUiState.containers.filter { it.stackName.isNullOrBlank() }
                    val rows = workspaceUiState.stacks +
                        if (standalone.isEmpty()) emptyList() else listOf(DockerStack(name = STANDALONE, containers = standalone))
                    if (rows.isEmpty()) {
                        item(key = "stacks-empty") {
                            Text(
                                dockerEmptyStateMessage(workspaceUiState.errorMessage),
                                color = if (workspaceUiState.errorMessage.isNullOrBlank()) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.error
                                },
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                    items(rows, key = { "stack-" + it.name }) { stack ->
                        val open = stack.name in expanded
                        StackRow(
                            stack = stack,
                            open = open,
                            onToggle = { expanded = if (open) expanded - stack.name else expanded + stack.name },
                            onContainerAction = { id, action -> workspaceViewModel.performContainerAction(id, action) },
                            onViewLogs = { workspaceViewModel.viewContainerLogs(it) },
                            onOpenConsole = { container ->
                                selectedHost?.let { onOpenDockerConsole(it.id, it.displayName, container.id, container.name) }
                            },
                        )
                    }
                }
            }
            }
        }
    }
    WorkspaceDialogs(viewModel = workspaceViewModel, uiState = workspaceUiState)
}

private const val STANDALONE = "Standalone containers"
private val HOST_CARD_MIN_WIDTH = 160.dp

@Composable
private fun ViewToggle(current: WorkspaceView, onSelect: (WorkspaceView) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 6.dp)) {
        WorkspaceView.entries.forEach { v ->
            FilterChip(
                selected = v == current,
                onClick = { onSelect(v) },
                label = { Text(v.title, fontSize = 12.sp) },
                shape = RoundedCornerShape(PanelCorner),
            )
        }
    }
}

@Composable
private fun HostCard(
    host: TermixHost,
    status: HostStatus,
    statusLine: String,
    usage: Float?,
    selected: Boolean,
    canWake: Boolean,
    onSelect: () -> Unit,
    onWake: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dot = when (status) {
        HostStatus.ONLINE -> EmeraldAccent
        HostStatus.DEGRADED, HostStatus.SLEEPING -> AmberAccent
        HostStatus.OFFLINE -> RoseError
        HostStatus.UNKNOWN -> MaterialTheme.colorScheme.outline
    }
    Surface(
        shape = RoundedCornerShape(PanelCorner),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            if (selected) 2.dp else 1.dp,
            if (selected) CyanPrimary else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
        ),
        modifier = modifier
            .clip(RoundedCornerShape(PanelCorner))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect),
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(dot))
                if (selected) {
                    Icon(Icons.Default.Check, contentDescription = null, tint = CyanPrimary, modifier = Modifier.size(14.dp))
                }
                Text(
                    host.displayName,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (canWake) {
                    IconButton(onClick = onWake, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.FlashOn, contentDescription = "Wake ${host.displayName}", tint = AmberAccent, modifier = Modifier.size(18.dp))
                    }
                }
            }
            Text(
                statusLine,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            LinearProgressIndicator(
                progress = { usage ?: 0f },
                modifier = Modifier.fillMaxWidth().height(3.dp).clip(ShapeFull),
                color = if ((usage ?: 0f) > 0.85f) RoseError else CyanPrimary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
            )
        }
    }
}

@Composable
private fun AttentionRow(item: AttentionItem, onClick: () -> Unit) {
    val color = when (item.severity) {
        AlertSeverity.CRITICAL -> RoseError
        AlertSeverity.WARNING -> AmberAccent
        AlertSeverity.INFO -> CyanPrimary
    }
    Surface(
        shape = RoundedCornerShape(PanelCorner),
        color = color.copy(alpha = 0.12f),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(PanelCorner)).clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(color))
            Text(item.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            item.detail?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
        }
    }
}

@Composable
private fun StackRow(
    stack: DockerStack,
    open: Boolean,
    onToggle: () -> Unit,
    onContainerAction: (String, com.onyxlens.helix.core.model.DockerContainerAction) -> Unit,
    onViewLogs: (DockerContainer) -> Unit,
    onOpenConsole: (DockerContainer) -> Unit,
) {
    val summary = stackSummary(stack)
    val color = if (summary.allUp) EmeraldAccent else if (summary.total == 0) MaterialTheme.colorScheme.onSurfaceVariant else AmberAccent
    Surface(shape = RoundedCornerShape(PanelCorner), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(DockTouchTarget)
                    .clickable(onClick = onToggle)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    if (open) Icons.Default.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = if (open) "Collapse ${stack.name}" else "Expand ${stack.name}",
                    modifier = Modifier.size(20.dp),
                )
                Text(stack.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(summary.label, color = color, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold))
            }
            if (open) {
                Column(
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    stack.containers.forEach { container ->
                        DockerContainerRow(
                            container = container,
                            onContainerAction = onContainerAction,
                            onViewLogs = onViewLogs,
                            onOpenConsole = onOpenConsole,
                        )
                    }
                }
            }
        }
    }
}
