package com.onyxlens.helix.ui.panels

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.ui.cockpit.DockTouchTarget
import com.onyxlens.helix.ui.cockpit.SectionLabel
import com.onyxlens.helix.ui.cockpit.showWakeBolt
import com.onyxlens.helix.ui.parts.HelixMenu
import com.onyxlens.helix.ui.parts.HelixMenuItem
import com.onyxlens.helix.ui.resolveHostStatus
import com.onyxlens.helix.ui.snippets.SnippetFailure
import com.onyxlens.helix.ui.snippets.SnippetsScreen
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.MonitoringViewModel
import com.onyxlens.helix.ui.state.SnippetRun
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import com.onyxlens.helix.ui.terminal.TerminalScreen
import com.onyxlens.helix.ui.theme.CornerMedium
import com.onyxlens.helix.ui.theme.HelixError
import com.onyxlens.helix.ui.theme.HelixHealthy
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextStrong

@Composable
fun TerminalPanel(
    terminalViewModel: TerminalViewModel,
    dashboardViewModel: DashboardViewModel,
    nav: PanelNavState,
    onNavChange: (PanelNavState) -> Unit,
    modifier: Modifier = Modifier,
    showSnippets: Boolean = true,
    monitoringViewModel: MonitoringViewModel? = null,
) {
    val activeTabHostId by terminalViewModel.uiState.collectSliceWithLifecycle {
        it.activeTab?.target?.hostId
    }
    val snippetsOpen = nav.leftTab == LeftTab.SNIPPETS
    // Only when somebody leaves the page here. It may be open in Tree while this panel is built.
    var wasOpen by remember { mutableStateOf(snippetsOpen) }
    LaunchedEffect(snippetsOpen) {
        if (wasOpen && !snippetsOpen) dashboardViewModel.snippets.close()
        wasOpen = snippetsOpen
    }
    BackHandler(enabled = snippetsOpen) { onNavChange(nav.selectLeftTab(LeftTab.TERMINAL)) }
    Column(modifier = modifier.fillMaxSize()) {
        if (snippetsOpen) {
            val dashboardUiState by dashboardViewModel.uiState.collectAsStateWithLifecycle()
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SectionLabel("Snippets", modifier = Modifier.weight(1f))
                TextButton(onClick = { onNavChange(nav.selectLeftTab(LeftTab.TERMINAL)) }) {
                    Text("Back to terminal", color = HelixText)
                }
            }
            SnippetsScreen(
                state = dashboardViewModel.snippets,
                snippets = dashboardUiState.snippets,
                hosts = dashboardUiState.hosts,
                firstHostId = PanelNavState.firstSnippetHostId(activeTabHostId, dashboardUiState.selectedHost?.id),
                run = dashboardUiState.snippetRun,
                onExecuteSnippet = dashboardViewModel::executeSnippet,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                onDismissOutput = dashboardViewModel::clearSnippetOutput,
            )
        } else {
            SnippetResultLeaf(dashboardViewModel = dashboardViewModel)
            TerminalScreen(
                viewModel = terminalViewModel,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                tabBarActions = {
                    TerminalTabBarActions(
                        terminalViewModel = terminalViewModel,
                        dashboardViewModel = dashboardViewModel,
                        monitoringViewModel = monitoringViewModel,
                        showSnippets = showSnippets,
                        onOpenSnippets = { onNavChange(nav.selectLeftTab(LeftTab.SNIPPETS)) },
                    )
                },
            )
        }
    }
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun SnippetResultLeaf(dashboardViewModel: DashboardViewModel) {
    val run by dashboardViewModel.uiState.collectSliceWithLifecycle { it.snippetRun }
    when (val ended = run) {
        is SnippetRun.Answered -> SnippetResultCard(ended.result, dashboardViewModel::clearSnippetOutput)
        is SnippetRun.Failed -> SnippetFailure(
            ended.reason,
            onDismiss = dashboardViewModel::clearSnippetOutput,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        SnippetRun.Idle, is SnippetRun.Running -> Unit
    }
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun TerminalTabBarActions(
    terminalViewModel: TerminalViewModel,
    dashboardViewModel: DashboardViewModel,
    monitoringViewModel: MonitoringViewModel?,
    showSnippets: Boolean,
    onOpenSnippets: () -> Unit,
) {
    val hosts by dashboardViewModel.uiState.collectSliceWithLifecycle { it.hosts }
    val healthSummary by dashboardViewModel.uiState.collectSliceWithLifecycle { it.healthSummary }
    val hostUpByKey = monitoringViewModel?.uiState?.collectSliceWithLifecycle {
        it.snapshot.hostUpByKey
    }?.value.orEmpty()

    HostPickerButton(
        hosts = hosts,
        onOpenSsh = terminalViewModel::openHostSshTab,
        onWake = dashboardViewModel::wakeHost,
        showWake = { showWakeBolt(resolveHostStatus(it, healthSummary, hostUpByKey)) },
    )
    if (showSnippets) {
        TextButton(
            onClick = onOpenSnippets,
            modifier = Modifier.height(DockTouchTarget),
        ) {
            Icon(HelixIcons.Play, contentDescription = null, tint = HelixTextStrong, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text("Snippets", color = HelixText, fontSize = 14.sp)
        }
    }
}

/** "+" on the terminal tab row: opens a host picker that starts an SSH session (wake button per host). */
@Composable
private fun HostPickerButton(
    hosts: List<TermixHost>,
    onOpenSsh: (TermixHost) -> Unit,
    onWake: (TermixHost) -> Unit,
    showWake: (TermixHost) -> Boolean,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.size(DockTouchTarget)) {
            Icon(HelixIcons.Add, contentDescription = "New terminal session", tint = HelixTextStrong)
        }
        HelixMenu(expanded = open, onDismiss = { open = false }) {
            if (hosts.isEmpty()) HelixMenuItem("No hosts available", onClick = { open = false }, enabled = false)
            hosts.forEach { host ->
                HelixMenuItem(
                    label = host.displayName,
                    icon = HelixIcons.Terminal,
                    // Wake only for hosts that are down, same rule as the host chips (showWakeBolt).
                    trailing = if (showWake(host)) {
                        {
                            IconButton(
                                onClick = {
                                    open = false
                                    onWake(host)
                                },
                                modifier = Modifier.size(DockTouchTarget),
                            ) {
                                Icon(
                                    HelixIcons.Power,
                                    contentDescription = "Wake ${host.displayName}",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    } else {
                        null
                    },
                    onClick = {
                        open = false
                        onOpenSsh(host)
                    },
                )
            }
        }
    }
}

@Composable
private fun SnippetResultCard(
    lastResult: com.onyxlens.helix.core.model.SnippetExecutionResult?,
    onDismissResult: () -> Unit,
) {
    val result = lastResult ?: return
    val color = if (result.success) HelixHealthy else HelixError
    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (result.success) "snippet ok" else "snippet failed",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = color,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismissResult, modifier = Modifier.size(32.dp)) {
                    Icon(
                        HelixIcons.Close,
                        contentDescription = "Dismiss snippet output",
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
            // Full output, scrollable (previously only the first line was shown).
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 160.dp)
                    .clip(RoundedCornerShape(CornerMedium))
                    .background(MaterialTheme.colorScheme.background)
                    .verticalScroll(rememberScrollState())
                    .padding(6.dp),
            ) {
                Text(
                    text = result.combinedOutput.ifBlank { "(no output)" },
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 14.sp,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}
