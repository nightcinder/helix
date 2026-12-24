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
import com.onyxlens.helix.ui.state.WorkspaceUiState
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
    val rows by workspaceViewModel.uiState.collectSliceWithLifecycle {
        WorkspaceUiState(actions = it.actions, endedAt = it.endedAt)
    }

    // Read with every check: a host may be booting at the first one, and a container can stop after it was read.
    val hostsToRead = remember(monitoring.snapshot, hosts) {
        monitoring.openAlerts.filter { it.isServiceDown() }
            .mapNotNull { MonitoringViewModel.resolveAlertTargetHost(it, hosts)?.id }
            .toSet()
    }
    LaunchedEffect(hostsToRead, monitoring.snapshot.lastUpdatedEpochMs) {
        workspaceViewModel.readContainersOf(hostsToRead)
    }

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
                last = container?.let {
                    rows.lastActionIn(RowKey(host.id, RowKey.Kind.CONTAINER, it.id), monitoring.openSince[alert.id])
                },
                open = onOpenHost,
                start = { on, stopped ->
                    workspaceViewModel.performContainerAction(stopped.id, DockerContainerAction.START, onHost = on.id)
                },
            )
        },
    )
}
