package com.onyxlens.helix.ui.panels

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onyxlens.helix.ui.cockpit.DockTouchTarget
import com.onyxlens.helix.ui.snippets.SnippetFailure
import com.onyxlens.helix.ui.snippets.SnippetOutput
import com.onyxlens.helix.ui.snippets.SnippetsScreen
import com.onyxlens.helix.ui.snippets.snippetResultTitle
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.MonitoringViewModel
import com.onyxlens.helix.ui.state.SnippetRun
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import com.onyxlens.helix.ui.terminal.TerminalBarButton
import com.onyxlens.helix.ui.terminal.TerminalScreen
import com.onyxlens.helix.ui.terminal.TerminalTabBar
import com.onyxlens.helix.ui.theme.CornerMedium
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.helixItem
import com.onyxlens.helix.ui.theme.helixItemColors

/** From this width the sessions and the buttons stand in one row. */
private val OneRowWidth = 320.dp

/** One row of sessions, and under it the session, the hosts to open one on, or the snippets. */
@Suppress("FunctionNaming", "LongParameterList") // Compose UI conventions.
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
    val chrome by terminalViewModel.uiState.collectSliceWithLifecycle { it.toChromeState() }
    val activeTab = chrome.activeTab
    var hostsAsked by rememberHostsAsked(activeTab?.id)
    val snippetsOpen = nav.leftTab == LeftTab.SNIPPETS
    val hostsOpen = !snippetsOpen && (hostsAsked || activeTab == null)
    val showTerminal = { onNavChange(nav.selectLeftTab(LeftTab.TERMINAL)) }
    // Without a session the list is all there is, and nobody chose it.
    val hostsChosen = hostsOpen && activeTab != null
    BackHandler(enabled = snippetsOpen || hostsChosen) {
        hostsAsked = false
        if (snippetsOpen) showTerminal()
    }
    Column(modifier = modifier.fillMaxSize()) {
        TerminalPanelHeader(
            snippetsOpen = snippetsOpen.takeIf { showSnippets || it },
            hostsChosen = hostsChosen,
            onHosts = {
                hostsAsked = !hostsOpen
                if (snippetsOpen) showTerminal()
            },
            onSnippets = {
                if (snippetsOpen) {
                    showTerminal()
                } else {
                    dashboardViewModel.snippets.reset()
                    onNavChange(nav.selectLeftTab(LeftTab.SNIPPETS))
                }
            },
        ) { place ->
            TerminalTabBar(
                tabs = chrome.tabs,
                activeTabId = activeTab?.id.takeIf { !snippetsOpen && !hostsOpen },
                isAlternateScreen = chrome.isAlternateScreen,
                onSelectTab = {
                    hostsAsked = false
                    terminalViewModel.selectTab(it)
                    if (snippetsOpen) showTerminal()
                },
                onCloseTab = terminalViewModel::closeTab,
                modifier = place,
            )
        }
        val body = Modifier.weight(1f).fillMaxWidth()
        SnippetResult(dashboardViewModel, shown = !snippetsOpen)
        when {
            snippetsOpen -> SnippetsPage(dashboardViewModel, activeTab?.target?.hostId, body)
            hostsOpen -> TerminalHostList(
                dashboardViewModel = dashboardViewModel,
                monitoringViewModel = monitoringViewModel,
                onOpen = { terminalViewModel.openHostSshTab(it) },
                modifier = body,
            )
            else -> TerminalScreen(viewModel = terminalViewModel, modifier = body, showTabBar = false)
        }
    }
}

/** A session that comes to the front, from here or from Workspace, is what the user wants to see. */
@Composable
private fun rememberHostsAsked(activeTabId: String?): MutableState<Boolean> {
    val hostsAsked = rememberSaveable { mutableStateOf(false) }
    var shownTabId by rememberSaveable { mutableStateOf(activeTabId) }
    // The first composition after a recreation keeps the host list that was opened with +.
    LaunchedEffect(activeTabId) {
        if (activeTabId != shownTabId) {
            shownTabId = activeTabId
            hostsAsked.value = false
        }
    }
    return hostsAsked
}

/** [snippetsOpen] is null when this panel has no snippets. */
@Suppress("FunctionNaming", "LongParameterList") // Compose UI conventions.
@Composable
private fun TerminalPanelHeader(
    snippetsOpen: Boolean?,
    hostsChosen: Boolean,
    onHosts: () -> Unit,
    onSnippets: () -> Unit,
    tabs: @Composable (Modifier) -> Unit,
) {
    val snippets: @Composable () -> Unit = {
        if (snippetsOpen != null) {
            TerminalBarButton("Snippets", isActive = snippetsOpen, onClick = onSnippets)
        }
    }
    BoxWithConstraints(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
        val space = Arrangement.spacedBy(8.dp)
        if (maxWidth < OneRowWidth) {
            // Beside the buttons not even one tab would fit.
            Column(verticalArrangement = space) {
                tabs(Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    NewSessionButton(hostsChosen, onHosts)
                    snippets()
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = space) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = space,
                ) {
                    tabs(Modifier.weight(1f, fill = false))
                    NewSessionButton(hostsChosen, onHosts)
                }
                snippets()
            }
        }
    }
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun NewSessionButton(chosen: Boolean, onClick: () -> Unit) {
    val colors = helixItemColors(chosen)
    Box(
        modifier = Modifier
            .size(DockTouchTarget)
            .helixItem(colors, RoundedCornerShape(CornerMedium))
            .selectable(selected = chosen, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            HelixIcons.Add,
            contentDescription = "New session",
            tint = colors.content,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun SnippetsPage(dashboardViewModel: DashboardViewModel, activeTabHostId: Long?, modifier: Modifier) {
    val dashboard by dashboardViewModel.uiState.collectAsStateWithLifecycle()
    SnippetsScreen(
        state = dashboardViewModel.snippets,
        snippets = dashboard.snippets,
        hosts = dashboard.hosts,
        firstHostId = PanelNavState.firstSnippetHostId(activeTabHostId, dashboard.selectedHost?.id),
        run = dashboard.snippetRun,
        onExecuteSnippet = dashboardViewModel::executeSnippet,
        modifier = modifier,
        onDismissOutput = dashboardViewModel::clearSnippetOutput,
    )
}

/** How a run ended after the user left Snippets, or when nobody dismissed it there. Snippets shows it itself. */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun SnippetResult(dashboardViewModel: DashboardViewModel, shown: Boolean) {
    if (!shown) return
    val run by dashboardViewModel.uiState.collectSliceWithLifecycle { it.snippetRun }
    val snippets by dashboardViewModel.uiState.collectSliceWithLifecycle { it.snippets }
    val hosts by dashboardViewModel.uiState.collectSliceWithLifecycle { it.hosts }
    val place = Modifier.padding(horizontal = 8.dp)
    when (val ended = run) {
        is SnippetRun.Answered -> SnippetOutput(
            result = ended.result,
            title = snippetResultTitle(ended.result, snippets, hosts),
            onDismiss = dashboardViewModel::clearSnippetOutput,
            modifier = place,
        )
        is SnippetRun.Failed -> SnippetFailure(ended.reason, dashboardViewModel::clearSnippetOutput, place)
        SnippetRun.Idle, is SnippetRun.Running -> Unit
    }
}
