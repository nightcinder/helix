@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.workspace

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.ui.panels.PanelNavState
import com.onyxlens.helix.ui.parts.PanelPages
import com.onyxlens.helix.ui.parts.RailDetail
import com.onyxlens.helix.ui.parts.RailItem
import com.onyxlens.helix.ui.resolveHostStatus
import com.onyxlens.helix.ui.state.DashboardUiState
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.MonitoringViewModel
import com.onyxlens.helix.ui.state.WorkspacePage
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonVariant
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import kotlinx.coroutines.delay

private const val METRICS_POLL_MS = 10_000L

/** Host reachability changes slowly, so it is asked for on every third metrics poll. */
private const val MONITORING_EVERY = 3

/** What the rail can point at. */
internal sealed interface WorkspaceTarget {
    data object Alerts : WorkspaceTarget
    data class Host(val id: Long) : WorkspaceTarget
}

/** Where Workspace can send the person. A null action has no button. */
@Stable
class WorkspaceLinks(
    val openConsole: (hostId: Long, hostName: String, containerId: String, containerName: String) -> Unit,
    val openTerminal: ((TermixHost) -> Unit)? = null,
    /** Null while a stream runs too: picking another PC then would only relabel the picture. */
    val stream: ((TermixHost) -> Unit)? = null,
    /** Null where this window has no desktop viewer or Termix did not report Selkies on the host. */
    val openDesktop: ((TermixHost) -> Unit)? = null,
)

/**
 * Hosts, their containers, files and metrics, and the open alerts: one rail and one detail, the same on the phone, in
 * a headset and on the glasses. Logs and editors cover the panel as a page. Nothing here opens a window.
 */
@Composable
fun WorkspacePanel(
    dashboardViewModel: DashboardViewModel,
    workspaceViewModel: WorkspaceViewModel,
    monitoringViewModel: MonitoringViewModel?,
    links: WorkspaceLinks,
    alertsOpen: Boolean,
    onAlertsOpenChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    alerts: @Composable () -> Unit,
) {
    val dashboard by dashboardViewModel.uiState.collectAsStateWithLifecycle()
    val workspace by workspaceViewModel.uiState.collectAsStateWithLifecycle()
    val alertLine = monitoringViewModel?.uiState?.collectSliceWithLifecycle(selector = ::alertSummary)?.value
        ?: Line("Not set up")
    val hostUpByKey = monitoringViewModel?.uiState
        ?.collectSliceWithLifecycle { it.snapshot.hostUpByKey }?.value.orEmpty()
    val host = dashboard.selectedHost

    // The dashboard's selection is the one selection: Workspace, snippets and metrics all follow it.
    LaunchedEffect(host?.id, workspace.selectedHostId) {
        PanelNavState.workspaceHostToSync(host?.id, workspace.selectedHostId)?.let(workspaceViewModel::selectHost)
    }
    PollMetrics(dashboardViewModel, monitoringViewModel, dashboard, host?.id.takeIf { !alertsOpen })

    // Held here because a page takes the place of the rail and the detail while it is open.
    var detailOpen by rememberSaveable { mutableStateOf(alertsOpen) }
    LaunchedEffect(alertsOpen) { if (alertsOpen) detailOpen = true }
    val detailState = rememberHostDetailState(host?.id)

    PanelPages(
        page = workspace.page,
        sameWhen = ::pageKey,
        modifier = modifier,
        pageContent = { WorkspacePageContent(it, workspaceViewModel) },
    ) {
        if (dashboard.hosts.isEmpty()) {
            NoHosts(dashboard, onRetry = dashboardViewModel::refreshHomelabData)
            return@PanelPages
        }
        RailDetail(
            items = railItems(dashboard, hostUpByKey, alertLine),
            selected = if (alertsOpen) WorkspaceTarget.Alerts else host?.let { WorkspaceTarget.Host(it.id) },
            onSelect = { target ->
                onAlertsOpenChange(target == WorkspaceTarget.Alerts)
                if (target is WorkspaceTarget.Host) {
                    // Pressing the host that is already open reads it again. A detached window has no other way.
                    if (target.id == workspace.selectedHostId && !alertsOpen) workspaceViewModel.refresh()
                    dashboardViewModel.selectHost(target.id)
                }
            },
            detailOpen = detailOpen,
            onDetailOpenChange = { open ->
                detailOpen = open
                // Leaving the alerts for the list ends "show alerts", so that asking for them again opens them again.
                if (!open && alertsOpen) onAlertsOpenChange(false)
            },
            backLabel = "All hosts",
        ) {
            when {
                alertsOpen -> alerts()
                host != null -> HostDetail(
                    host = host,
                    status = resolveHostStatus(host, dashboard.healthSummary, hostUpByKey),
                    dashboard = dashboard,
                    workspace = workspace,
                    state = detailState,
                    dashboardViewModel = dashboardViewModel,
                    workspaceViewModel = workspaceViewModel,
                    links = links,
                )
            }
        }
    }
}

/** Typing or saving changes the page but not which page it is. */
private fun pageKey(page: WorkspacePage): Any = when (page) {
    is WorkspacePage.Logs -> page.hostId to page.container.id
    is WorkspacePage.Editor -> page.hostId to page.target
}

private fun railItems(
    dashboard: DashboardUiState,
    hostUpByKey: Map<String, Boolean>,
    alerts: Line,
): List<RailItem<WorkspaceTarget>> {
    val warn = alerts.tone != Tone.NORMAL
    return listOf(RailItem<WorkspaceTarget>(WorkspaceTarget.Alerts, "Alerts", alerts.text, warn)) +
        dashboard.hosts.map { host ->
            val live = dashboard.liveMetrics[host.id]
            RailItem(
                key = WorkspaceTarget.Host(host.id),
                name = host.displayName,
                summary = hostSummary(
                    status = resolveHostStatus(host, dashboard.healthSummary, hostUpByKey),
                    cpuPercent = live?.cpuPercent,
                    diskPercent = live?.diskPercent,
                ),
            )
        }
}

/** Keeps the meters of [hostId] fresh while the panel can be seen. */
@Composable
private fun PollMetrics(
    dashboardViewModel: DashboardViewModel,
    monitoringViewModel: MonitoringViewModel?,
    dashboard: DashboardUiState,
    hostId: Long?,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val current by rememberUpdatedState(dashboard)
    LaunchedEffect(hostId, lifecycle) {
        if (hostId == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var tick = 0
            while (true) {
                dashboardViewModel.refreshMetricsForHost(hostId)
                if (tick % MONITORING_EVERY == 0) monitoringViewModel?.refresh(current.hosts, current.wolDevices)
                tick++
                delay(METRICS_POLL_MS)
            }
        }
    }
}

@Composable
private fun NoHosts(dashboard: DashboardUiState, onRetry: () -> Unit) {
    val error = dashboard.errorMessage
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when {
            dashboard.isLoading -> CircularProgressIndicator(color = HelixTextSecondary)
            error != null -> Notice("Can't reach Termix", "Hosts, files and terminals come from it.\n$error", onRetry)
            else -> Notice("No hosts yet", "Add a host in Termix and it shows up here.", onRetry)
        }
    }
}

/** A state that takes the whole panel: what is wrong, what it means, and the one thing to do. */
@Composable
internal fun Notice(title: String, detail: String, onRetry: () -> Unit) {
    Column(
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge, color = HelixText)
        Text(
            detail,
            style = MaterialTheme.typography.bodyLarge,
            color = HelixTextSecondary,
            textAlign = TextAlign.Center,
        )
        HelixButton("Retry", onRetry, variant = HelixButtonVariant.Secondary)
    }
}

internal enum class HostTab(val title: String) { STACKS("Stacks"), FILES("Files"), METRICS("Metrics") }

/** What is open in the detail of one host. A new host starts from the top. */
@Stable
internal class HostDetailState(val list: LazyListState) {
    /** Null until a tab is picked; then the first tab with something in it shows. */
    var tab by mutableStateOf<HostTab?>(null)

    /** One stack is open at a time, by name. */
    var openStack by mutableStateOf<String?>(null)

    /** The row that shows its extra actions or asks before it stops something. One at a time. */
    var asking by mutableStateOf<RowQuestion?>(null)
}

internal data class RowQuestion(val rowId: String, val kind: Kind) {
    enum class Kind { ACTIONS, CONFIRM }
}

@Composable
private fun rememberHostDetailState(hostId: Long?): HostDetailState {
    val list = rememberLazyListState()
    val state = remember(hostId) { HostDetailState(list) }
    LaunchedEffect(hostId) { list.scrollToItem(0) }
    return state
}

internal fun HostStatus.isDown(): Boolean = this == HostStatus.OFFLINE || this == HostStatus.SLEEPING
