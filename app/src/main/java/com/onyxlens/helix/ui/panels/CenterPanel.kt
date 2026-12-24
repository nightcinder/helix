package com.onyxlens.helix.ui.panels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.ui.cockpit.DockTouchTarget
import com.onyxlens.helix.ui.cockpit.showWakeBolt
import com.onyxlens.helix.ui.dashboard.WolStatusBanner
import com.onyxlens.helix.ui.resolveHostStatus
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.MonitoringViewModel
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import com.onyxlens.helix.ui.stream.StreamScreen
import com.onyxlens.helix.ui.theme.CornerMedium
import com.onyxlens.helix.ui.theme.HelixFilterChip
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixStatusDot
import com.onyxlens.helix.ui.toHelixStatus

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
        hostUpByKey = hostUpByKey,
    )
}

/** Host chips with a status dot, a filter, and a Wake button on hosts that are down. Shows the result of a wake. */
@Composable
fun HostPicker(
    dashboardViewModel: DashboardViewModel,
    selectedId: Long?,
    onSelect: (TermixHost) -> Unit,
    modifier: Modifier = Modifier,
    hostUpByKey: Map<String, Boolean> = emptyMap(),
) {
    val hostsList by dashboardViewModel.uiState.collectSliceWithLifecycle { it.hosts }
    val healthSummary by dashboardViewModel.uiState.collectSliceWithLifecycle { it.healthSummary }
    val wolStatus by dashboardViewModel.uiState.collectSliceWithLifecycle { it.wolStatus }
    var query by remember { mutableStateOf("") }
    var searchOpen by remember { mutableStateOf(false) }
    val hosts = remember(hostsList, query) { filterHosts(hostsList, query) }

    Column(modifier = modifier.fillMaxWidth()) {
        if (searchOpen) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Filter hosts") },
                leadingIcon = { Icon(HelixIcons.Search, contentDescription = null) },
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
                Icon(HelixIcons.Search, contentDescription = "Filter hosts", modifier = Modifier.size(18.dp))
            }
            LazyRow(
                modifier = Modifier.weight(1f),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(end = 8.dp, top = 4.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(hosts, key = { it.id }) { host ->
                    val status = resolveHostStatus(host, healthSummary, hostUpByKey)
                    // Wake sits beside the chip (not nested inside it) so a pinch cannot hit the wrong control.
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        HelixFilterChip(
                            selected = host.id == selectedId,
                            onClick = { onSelect(host) },
                            leadingIcon = { HelixStatusDot(status.toHelixStatus()) },
                            label = { Text(host.displayName, maxLines = 1) },
                        )
                        // Wake only appears on hosts that are down, in a neutral tone: amber reads as a warning.
                        if (showWakeBolt(status)) {
                            IconButton(onClick = { dashboardViewModel.wakeHost(host) }, modifier = Modifier.size(DockTouchTarget)) {
                                Icon(
                                    HelixIcons.Power,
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
