@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.panels

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.model.WolWakeResult
import com.onyxlens.helix.ui.cockpit.showWakeBolt
import com.onyxlens.helix.ui.resolveHostStatus
import com.onyxlens.helix.ui.state.DashboardUiState
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.MonitoringViewModel
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import com.onyxlens.helix.ui.stream.offersWake
import com.onyxlens.helix.ui.theme.CornerLarge
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonVariant
import com.onyxlens.helix.ui.theme.HelixError
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import com.onyxlens.helix.ui.theme.HelixTile
import com.onyxlens.helix.ui.theme.helixItem
import com.onyxlens.helix.ui.theme.helixItemColors
import com.onyxlens.helix.ui.workspace.hostSummary
import com.onyxlens.helix.ui.workspace.uptimeLabel
import kotlinx.coroutines.delay

private const val WAKE_CHECK_MS = 5_000L
private const val WAKE_CHECKS = 18

/** The hosts a terminal can open on. A host that is off can be woken from here. */
@Composable
internal fun TerminalHostList(
    dashboardViewModel: DashboardViewModel,
    monitoringViewModel: MonitoringViewModel?,
    onOpen: (TermixHost) -> Unit,
    modifier: Modifier = Modifier,
) {
    val dashboard by dashboardViewModel.uiState.collectAsStateWithLifecycle()
    val hostUpByKey = monitoringViewModel?.uiState?.collectSliceWithLifecycle {
        it.snapshot.hostUpByKey
    }?.value.orEmpty()
    val hosts = dashboard.hosts.filter { it.enableTerminal }
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Open a session", style = MaterialTheme.typography.headlineMedium, color = HelixText)
        if (hosts.isEmpty()) NoHosts(dashboard, onRefresh = dashboardViewModel::refreshHomelabData)
        hosts.forEach { host ->
            key(host.id) {
                HostRow(
                    host = host,
                    status = resolveHostStatus(host, dashboard.healthSummary, hostUpByKey),
                    dashboard = dashboard,
                    dashboardViewModel = dashboardViewModel,
                    onOpen = { onOpen(host) },
                )
            }
        }
    }
}

@Composable
private fun NoHosts(dashboard: DashboardUiState, onRefresh: () -> Unit) {
    val words = when {
        dashboard.isLoading -> "Loading the hosts"
        dashboard.hosts.isEmpty() -> "No hosts from Termix"
        else -> "The terminal is turned off for every host in Termix"
    }
    Text(words, style = MaterialTheme.typography.bodyLarge, color = HelixTextSecondary)
    if (!dashboard.isLoading) HelixButton("Refresh", onClick = onRefresh, variant = HelixButtonVariant.Secondary)
}

private enum class Wake { IDLE, WAKING, STILL_OFF }

/** One try to wake one host, for as long as the list is open. */
@Stable
private class HostWake {
    var step by mutableStateOf(Wake.IDLE)
    var refusal by mutableStateOf<String?>(null)

    val words: String?
        get() = refusal ?: wakeWords(step)

    fun moveTo(next: Wake, why: String? = null) {
        step = next
        refusal = why
    }
}

@Composable
private fun rememberHostWake(down: Boolean, refused: String?, onCheck: () -> Unit): HostWake {
    val wake = remember { HostWake() }
    // The answer of Termix. The step is a key too: a second refusal can have the same words as the first.
    LaunchedEffect(refused, wake.step) {
        if (wake.step == Wake.WAKING && refused != null) wake.moveTo(Wake.IDLE, refused)
    }
    LaunchedEffect(down, wake.step) {
        if (!down) {
            wake.moveTo(Wake.IDLE)
        } else if (wake.step == Wake.WAKING) {
            repeat(WAKE_CHECKS) {
                delay(WAKE_CHECK_MS)
                onCheck()
            }
            wake.moveTo(Wake.STILL_OFF)
        }
    }
    return wake
}

@Composable
private fun HostRow(
    host: TermixHost,
    status: HostStatus,
    dashboard: DashboardUiState,
    dashboardViewModel: DashboardViewModel,
    onOpen: () -> Unit,
) {
    val down = showWakeBolt(status)
    val wake = rememberHostWake(
        down = down,
        refused = dashboard.wolStatus?.refusalFor(host.id),
        onCheck = dashboardViewModel::refreshHostStatus,
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .helixItem(helixItemColors(false, idleContainer = HelixTile), RoundedCornerShape(CornerLarge))
            .clickable(role = Role.Button, onClick = onOpen)
            .heightIn(min = 56.dp)
            .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(host.displayName, style = MaterialTheme.typography.bodyLarge, color = HelixText, maxLines = 1)
            val uptime = uptimeLabel(dashboard.liveMetrics[host.id]?.uptimeSeconds).takeIf { !down }
            Text(
                wake.words ?: uptime ?: hostSummary(status, null, null),
                style = MaterialTheme.typography.bodyMedium,
                color = if (wake.refusal != null) HelixError else HelixTextSecondary,
            )
        }
        if (offersWake(host, status, dashboard.wolDevices)) {
            HelixButton(
                label = "Wake",
                onClick = {
                    wake.moveTo(Wake.WAKING)
                    dashboardViewModel.wakeHost(host)
                },
                variant = HelixButtonVariant.Secondary,
                pending = wake.step == Wake.WAKING,
            )
        }
    }
}

private fun wakeWords(wake: Wake): String? = when (wake) {
    Wake.IDLE -> null
    Wake.WAKING -> "Waking"
    Wake.STILL_OFF -> "It did not wake up"
}

private fun WolWakeResult.refusalFor(id: Long): String? =
    if (success || (hostId != null && hostId != id)) {
        null
    } else {
        message?.takeIf { it.isNotBlank() } ?: "The wake call failed"
    }
