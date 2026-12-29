package com.onyxlens.helix.ui.stream

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.onyxlens.helix.core.model.HealthSummary
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.SiteConfig
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.model.WolDevice
import com.onyxlens.helix.ui.cockpit.showWakeBolt
import com.onyxlens.helix.ui.resolveHostStatus
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.MonitoringViewModel
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import com.onyxlens.helix.ui.workspace.canStreamFrom

/** What the launch screen needs from Termix. */
@Immutable
private data class HostsSlice(
    val hosts: List<TermixHost>,
    val health: HealthSummary?,
    val wolDevices: List<WolDevice>,
    val loading: Boolean,
    val failed: Boolean,
)

/**
 * The PCs for the launch screen of every layout, with the status that the rest of the app shows for them too.
 * [pickHere] is false where the layout picks the PC elsewhere.
 */
@Composable
internal fun rememberLaunchHosts(
    streamViewModel: StreamViewModel,
    dashboardViewModel: DashboardViewModel,
    monitoringViewModel: MonitoringViewModel?,
    pickHere: Boolean,
    onShowStream: (TermixHost) -> Unit = streamViewModel::selectHost,
): LaunchHosts {
    val slice by dashboardViewModel.uiState.collectSliceWithLifecycle {
        HostsSlice(it.hosts, it.healthSummary, it.wolDevices, it.isLoading, it.errorMessage != null)
    }
    val hostUpByKey = monitoringViewModel?.uiState?.collectSliceWithLifecycle {
        it.snapshot.hostUpByKey
    }?.value.orEmpty()
    val showStream by rememberUpdatedState(onShowStream)
    return remember(streamViewModel, dashboardViewModel, slice, hostUpByKey, pickHere) {
        val allHosts = slice.hosts.map { host ->
            LaunchHost(host, resolveHostStatus(host, slice.health, hostUpByKey), canWake(host, slice.wolDevices))
        }
        LaunchHosts(
            hosts = allHosts,
            pickHere = pickHere,
            loading = slice.loading,
            failed = slice.failed,
            onRefresh = dashboardViewModel::refreshHomelabData,
            onWake = { host -> streamViewModel.wakeAndStart(host, dashboardViewModel.pcWaker) },
            onShowStream = { host -> showStream(host) },
            pickable = allHosts.filter { isMoonlightHost(it.host) },
        )
    }
}

/**
 * The Termix hosts that really are Moonlight PCs: a Windows machine or the configured stream host. Linux servers,
 * root-tools entries and other Termix hosts never appear as moonlight targets.
 */
internal fun isMoonlightHost(host: TermixHost): Boolean =
    canStreamFrom(host) || (SiteConfig.STREAM_HOST.isNotBlank() && host.ip == SiteConfig.STREAM_HOST)

/** The Termix hosts that can be Moonlight targets, in their original order. */
internal fun moonlightHosts(hosts: List<TermixHost>): List<TermixHost> = hosts.filter(::isMoonlightHost)

/** True when Termix or the build knows how to wake [host]. */
internal fun canWake(host: TermixHost, devices: List<WolDevice>): Boolean =
    host.macAddress != null ||
        host.effectiveHomelabProfile?.wolMacAddress != null ||
        devices.any { it.hostId == host.id }

/**
 * The rule for a Wake button beside a host: [host] is down, and there is a way to wake it. A stream that got no answer
 * offers Wake also when Termix says that the PC is on.
 */
internal fun offersWake(host: TermixHost, status: HostStatus, devices: List<WolDevice>): Boolean =
    showWakeBolt(status) && canWake(host, devices)
