@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.workspace

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onyxlens.helix.core.model.DockerContainerAction
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.MonitoringUiState
import com.onyxlens.helix.ui.state.MonitoringViewModel
import com.onyxlens.helix.ui.state.RowKey
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle

/** The alerts as an item of Workspace: each row goes to its host, or starts the container that is down. */
@Composable
internal fun WorkspaceAlerts(
    dashboardViewModel: DashboardViewModel,
    workspaceViewModel: WorkspaceViewModel,
    monitoringViewModel: MonitoringViewModel?,
    onOpenHost: (TermixHost) -> Unit,
) {
    val hosts by dashboardViewModel.uiState.collectSliceWithLifecycle { it.hosts }
    val wolDevices by dashboardViewModel.uiState.collectSliceWithLifecycle { it.wolDevices }
    val monitoring = monitoringViewModel?.uiState?.collectAsStateWithLifecycle()?.value ?: MonitoringUiState()
    val containers by workspaceViewModel.containersByHost.collectAsStateWithLifecycle()
    val rowActions by workspaceViewModel.uiState.collectSliceWithLifecycle { it.actions }

    // A host that was never opened has no containers here yet, and one that was may have changed since. Read again for
    // each new alert, because a container of the same host was still running at the last one.
    val hostOfAlert = remember(monitoring.snapshot, hosts) {
        monitoring.openAlerts.filter { it.isServiceDown() }
            .mapNotNull { alert -> MonitoringViewModel.resolveAlertTargetHost(alert, hosts)?.let { alert.id to it.id } }
            .toMap()
    }
    LaunchedEffect(hostOfAlert) { workspaceViewModel.readContainersOf(hostOfAlert.values.toSet()) }

    AlertList(
        state = monitoring,
        hosts = hosts,
        onCheck = {
            if (monitoringViewModel != null && hosts.isNotEmpty()) {
                monitoringViewModel.refresh(hosts, wolDevices)
            } else {
                dashboardViewModel.refreshHomelabData()
            }
        },
        action = { alert, host ->
            val container = host?.let { containerOf(alert, containers[it.id].orEmpty()) }
            workspaceAction(
                host = host,
                container = container,
                last = container?.let { rowActions[RowKey(host.id, RowKey.Kind.CONTAINER, it.id)] },
                open = onOpenHost,
                start = { on, stopped ->
                    workspaceViewModel.performContainerAction(stopped.id, DockerContainerAction.START, onHost = on.id)
                },
            )
        },
    )
}
