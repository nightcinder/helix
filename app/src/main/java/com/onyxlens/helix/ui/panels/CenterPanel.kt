package com.onyxlens.helix.ui.panels

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.onyxlens.helix.core.model.HealthSummary
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.model.WolDevice
import com.onyxlens.helix.core.model.WolWakeResult
import com.onyxlens.helix.ui.resolveHostStatus
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.MonitoringViewModel
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import com.onyxlens.helix.ui.stream.LaunchHost
import com.onyxlens.helix.ui.stream.LaunchHosts
import com.onyxlens.helix.ui.stream.StreamScreen

@Composable
fun CenterPanel(
    streamViewModel: StreamViewModel,
    dashboardViewModel: DashboardViewModel,
    modifier: Modifier = Modifier,
    monitoringViewModel: MonitoringViewModel? = null,
    phone: Boolean = false,
) {
    // StreamScreen is the only child, so it and its SurfaceView stay mounted across connects. The PCs are only read
    // while the launch screen shows them. The streaming controls live in the header / dock, so nothing is drawn over
    // the video.
    StreamScreen(
        viewModel = streamViewModel,
        modifier = modifier.fillMaxSize(),
        controlsInHeader = true,
        phone = phone,
        launchHosts = { launchHosts(dashboardViewModel, monitoringViewModel) },
    )
}

/** What the launch screen needs from Termix. */
@Immutable
private data class HostsSlice(
    val hosts: List<TermixHost>,
    val health: HealthSummary?,
    val wolDevices: List<WolDevice>,
    val loading: Boolean,
    val failed: Boolean,
    val wake: WolWakeResult?,
)

@Composable
private fun launchHosts(
    dashboardViewModel: DashboardViewModel,
    monitoringViewModel: MonitoringViewModel?,
): LaunchHosts {
    val slice by dashboardViewModel.uiState.collectSliceWithLifecycle {
        HostsSlice(it.hosts, it.healthSummary, it.wolDevices, it.isLoading, it.errorMessage != null, it.wolStatus)
    }
    val hostUpByKey = monitoringViewModel?.uiState?.collectSliceWithLifecycle {
        it.snapshot.hostUpByKey
    }?.value.orEmpty()
    return remember(dashboardViewModel, slice, hostUpByKey) {
        LaunchHosts(
            hosts = slice.hosts.map { host ->
                LaunchHost(host, resolveHostStatus(host, slice.health, hostUpByKey), canWake(host, slice.wolDevices))
            },
            loading = slice.loading,
            failed = slice.failed,
            onRefresh = dashboardViewModel::refreshHomelabData,
            onWake = dashboardViewModel::wakeHost,
            wake = slice.wake,
        )
    }
}

/** True when Termix or the build knows how to wake [host]. */
internal fun canWake(host: TermixHost, devices: List<WolDevice>): Boolean =
    host.macAddress != null ||
        host.effectiveHomelabProfile?.wolMacAddress != null ||
        devices.any { it.hostId == host.id }
