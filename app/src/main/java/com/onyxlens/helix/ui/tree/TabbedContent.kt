package com.onyxlens.helix.ui.tree

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onyxlens.helix.ui.stream.rememberLaunchHosts
import com.onyxlens.helix.ui.theme.CornerLarge
import com.onyxlens.helix.ui.theme.CornerMedium
import com.onyxlens.helix.ui.theme.HelixAction
import com.onyxlens.helix.ui.theme.HelixEdge
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonVariant
import com.onyxlens.helix.ui.theme.HelixError
import com.onyxlens.helix.ui.theme.HelixHealthy
import com.onyxlens.helix.ui.theme.HelixHeader
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixPanel
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import com.onyxlens.helix.ui.theme.HelixTextStrong
import com.onyxlens.helix.ui.theme.HelixTile
import com.onyxlens.helix.ui.theme.HelixWarning
import androidx.compose.foundation.layout.wrapContentWidth
import com.onyxlens.helix.ui.theme.helixItem
import com.onyxlens.helix.ui.theme.helixItemColors
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.LiveHostMetrics
import com.onyxlens.helix.core.model.MAX_RECONNECTS
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.ui.cockpit.EmbeddedMediaState
import com.onyxlens.helix.ui.cockpit.LocalEmbeddedMediaHost
import com.onyxlens.helix.ui.cockpit.MediaPlacement
import com.onyxlens.helix.ui.monitoring.AlertCountBadge
import com.onyxlens.helix.ui.dashboard.MetricGaugeCard
import com.onyxlens.helix.ui.resolveHostStatus
import com.onyxlens.helix.ui.monitoring.PrometheusHostMetricsSection
import com.onyxlens.helix.ui.house.HousePanel
import com.onyxlens.helix.ui.panels.MediaArea
import com.onyxlens.helix.ui.parts.PageOver
import com.onyxlens.helix.ui.parts.PanelPage
import com.onyxlens.helix.ui.parts.PanelPages
import com.onyxlens.helix.ui.parts.rememberKeepInSight
import com.onyxlens.helix.ui.settings.CanOpenSettings
import com.onyxlens.helix.ui.settings.SettingsPanel
import com.onyxlens.helix.ui.settings.SettingsSection
import com.onyxlens.helix.ui.settings.SettingsState
import com.onyxlens.helix.ui.desktop.DesktopTabContent
import com.onyxlens.helix.ui.settings.settingsShowsProblemInline
import com.onyxlens.helix.ui.state.DashboardUiState
import com.onyxlens.helix.ui.state.DesktopViewModel
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.FileEdit
import com.onyxlens.helix.ui.state.MonitoringUiState
import com.onyxlens.helix.ui.state.MonitoringViewModel
import com.onyxlens.helix.ui.state.StreamSurface
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.ownerSubject
import com.onyxlens.helix.ui.state.ownerTabId
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.TreeUiState
import com.onyxlens.helix.ui.state.TreeViewModel
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import com.onyxlens.helix.ui.stream.StreamScreen
import com.onyxlens.helix.ui.stream.isFromAnotherPcThan
import com.onyxlens.helix.ui.stream.isInAppStreaming
import com.onyxlens.helix.ui.terminal.TerminalScreen
import com.onyxlens.helix.ui.workspace.AlertList
import com.onyxlens.helix.ui.workspace.terminalAction
import kotlinx.coroutines.delay

/** Everything the tab contents need; one object so each layout wires it once. */
@Stable
class TabEnv(
    val tree: TreeViewModel,
    val treeState: TreeUiState,
    val terminal: TerminalViewModel,
    val stream: StreamViewModel,
    val dashboard: DashboardViewModel,
    val dashboardState: DashboardUiState,
    val onCloseTab: (ContentTab) -> Unit,
    val monitoring: MonitoringViewModel?,
    /** Pops out or docks the stream of the tab it is called for; null where the layout has no pop-out. */
    val onToggleStreamPopOut: ((ContentTab) -> Unit)? = null,
    val monitoringState: MonitoringUiState = MonitoringUiState(),
    val onOpenHostTerminal: (TermixHost) -> Unit = {},
    val onShowStream: (TermixHost) -> Unit,
    val settings: SettingsState = SettingsState(),
    val onOpenSettings: (SettingsSection) -> Unit = {},
    /** Whether this layout draws its own banner for a failed Settings save or refresh. */
    val settingsProblemInBanner: Boolean = true,
    val desktop: DesktopViewModel? = null,
)

enum class TabPivotAction(val label: String) {
    TERMINAL("Terminal"),
    FILES("Files"),
    METRICS("Metrics"),
    STREAM("Stream"),
    NEW_SSH("+ SSH"),
    LOGS("Logs"),
    DOCKER_CONSOLE("Console"),
}

fun TabKind.icon(): ImageVector = when (this) {
    TabKind.TERMINAL -> HelixIcons.Terminal
    TabKind.FILES -> HelixIcons.Folder
    TabKind.LOGS -> HelixIcons.File
    TabKind.STREAM -> HelixIcons.Screen
    TabKind.METRICS -> HelixIcons.Metrics
    TabKind.ALERTS -> HelixIcons.Bell
    TabKind.SETTINGS -> HelixIcons.Settings
    TabKind.SNIPPETS -> HelixIcons.Code
    TabKind.HOUSE -> HelixIcons.House
    TabKind.MEDIA -> HelixIcons.Media
    TabKind.DESKTOP -> HelixIcons.Desktop
}

/**
 * Compact (single-pane) tab switcher shown under the tree: every open tab is one chip, tap selects it
 * and [onOpen] navigates to the detail pane.
 */
@Composable
fun OpenTabsStrip(
    tabs: TabsState,
    onSelect: (ContentTab) -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    alertCount: Int = 0,
    hasCriticalAlerts: Boolean = false,
) {
    if (tabs.tabs.isEmpty()) return
    val row = rememberKeepInSight()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        Text(
            "Open tabs (${tabs.tabs.size})",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 12.dp, top = 6.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(row.scroll).padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            tabs.tabs.forEach { tab ->
                val selected = tab.id == tabs.activeId
                val colors = helixItemColors(selected, idleContainer = HelixTile)
                Surface(
                    modifier = (if (selected) row.child else Modifier)
                        .clip(RoundedCornerShape(CornerMedium))
                        .selectable(selected = selected, role = Role.Tab) {
                            onSelect(tab)
                            onOpen()
                        },
                    color = colors.container,
                    shape = RoundedCornerShape(CornerMedium),
                    border = colors.edge,
                ) {
                    Row(
                        modifier = Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(tab.kind.icon(), null, Modifier.size(20.dp), tint = colors.secondary)
                        Text(
                            tab.tabLabel(),
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.content,
                            maxLines = 1,
                        )
                        if (tab.kind == TabKind.ALERTS) {
                            AlertCountBadge(count = alertCount, hasCritical = hasCriticalAlerts)
                        }
                    }
                }
            }
        }
    }
}

/** Tab bar + content for the active tab. [onBack] is shown only in single-pane (compact) layouts. */
@Composable
fun TabbedContent(
    tabs: TabsState,
    onSelect: (ContentTab) -> Unit,
    onClose: (ContentTab) -> Unit,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    alertCount: Int = 0,
    hasCriticalAlerts: Boolean = false,
    streamSurface: StreamSurface = StreamSurface.InTab,
    canPopOutStream: Boolean = false,
    onToggleStreamPopOut: ((ContentTab) -> Unit)? = null,
    onPivot: ((ContentTab, TabPivotAction) -> Unit)? = null,
    emptyContent: (@Composable () -> Unit)? = null,
    content: @Composable (ContentTab) -> Unit,
) {
    val row = rememberKeepInSight()
    Column(modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars).background(HelixPanel)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (onBack != null) {
                IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                    Icon(HelixIcons.Back, contentDescription = "Back to tree", tint = HelixText)
                }
            }
            Row(
                modifier = Modifier.weight(1f).horizontalScroll(row.scroll),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tabs.tabs.forEach { tab ->
                    ContentTabChip(
                        tab = tab,
                        selected = tab.id == tabs.activeId,
                        alertCount = if (tab.kind == TabKind.ALERTS) alertCount else 0,
                        hasCriticalAlerts = hasCriticalAlerts,
                        canPopOut = canPopOutStream && streamSurface == StreamSurface.InTab,
                        onSelect = { onSelect(tab) },
                        onClose = { onClose(tab) },
                        onPopOut = onToggleStreamPopOut?.let { toggle -> { toggle(tab) } },
                        modifier = if (tab.id == tabs.activeId) row.child else Modifier,
                    )
                }
            }
        }
        val active = tabs.active
        if (active != null && active.hostId != null && onPivot != null) {
            val pivotActions = if (active.containerId != null) {
                listOf(TabPivotAction.LOGS, TabPivotAction.DOCKER_CONSOLE)
            } else {
                listOf(
                    TabPivotAction.TERMINAL,
                    TabPivotAction.FILES,
                    TabPivotAction.METRICS,
                    TabPivotAction.STREAM,
                    TabPivotAction.NEW_SSH,
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                pivotActions.forEach { action ->
                    val isCurrent = (action == TabPivotAction.TERMINAL && active.kind == TabKind.TERMINAL) ||
                        (action == TabPivotAction.FILES && active.kind == TabKind.FILES) ||
                        (action == TabPivotAction.METRICS && active.kind == TabKind.METRICS) ||
                        (action == TabPivotAction.STREAM && active.kind == TabKind.STREAM) ||
                        (action == TabPivotAction.LOGS && active.kind == TabKind.LOGS)
                    val colors = helixItemColors(isCurrent, idleContainer = HelixTile)
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(CornerMedium))
                            .selectable(selected = isCurrent, role = Role.Tab) { onPivot(active, action) },
                        color = colors.container,
                        shape = RoundedCornerShape(CornerMedium),
                        border = colors.edge,
                    ) {
                        Text(
                            text = action.label,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.content,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .wrapContentWidth()
                                .padding(horizontal = 12.dp, vertical = 14.dp),
                        )
                    }
                }
            }
        }
        val panelShape = RoundedCornerShape(CornerLarge)
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(start = 8.dp, end = 8.dp, bottom = 8.dp)
                .clip(panelShape)
                .background(HelixHeader)
                .border(HelixEdge.Tile, panelShape),
        ) {
            if (active == null) {
                if (emptyContent != null) {
                    emptyContent()
                } else {
                    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        Text(
                            "Pick something on the left to open it here.",
                            color = HelixTextSecondary,
                            style = MaterialTheme.typography.bodyLarge,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            } else {
                content(active)
            }
        }
    }
}

internal fun ContentTab.tabLabel(): String =
    if (kind.isGlobal) title else title.substringAfter(" · ", title)

@Composable
private fun ContentTabChip(
    tab: ContentTab,
    selected: Boolean,
    alertCount: Int,
    hasCriticalAlerts: Boolean,
    canPopOut: Boolean,
    onSelect: () -> Unit,
    onClose: () -> Unit,
    onPopOut: (() -> Unit)?,
    modifier: Modifier,
) {
    val colors = helixItemColors(selected, idleContainer = Color.Transparent)
    val shape = RoundedCornerShape(CornerLarge)
    Row(
        modifier = modifier.heightIn(min = 48.dp).helixItem(colors, shape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .selectable(selected = selected, role = Role.Tab, onClick = onSelect)
                .semantics { contentDescription = "Select ${tab.title}" }
                .padding(start = 14.dp, end = if (onPopOut != null) 4.dp else 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                tab.kind.icon(),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = colors.secondary,
            )
            Text(
                tab.tabLabel(),
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = colors.content,
                maxLines = 1,
            )
            if (alertCount > 0) {
                AlertCountBadge(count = alertCount, hasCritical = hasCriticalAlerts)
            }
        }
        val canPopOutHere = selected && tab.kind == TabKind.STREAM && canPopOut
        if (canPopOutHere && onPopOut != null) {
            IconButton(onClick = onPopOut, modifier = Modifier.size(48.dp)) {
                Icon(
                    HelixIcons.PopOut,
                    contentDescription = "Pop out stream",
                    modifier = Modifier.size(20.dp),
                    tint = HelixTextStrong,
                )
            }
        }
        IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
            Icon(
                HelixIcons.Close,
                contentDescription = "Close ${tab.title}",
                modifier = Modifier.size(16.dp),
                tint = HelixTextStrong,
            )
        }
    }
}

/** The content of the active tab. Settings and Media lie over the tab that they go back to, [under] them. */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
fun TabPages(active: ContentTab, under: ContentTab?, env: TabEnv) {
    val streaming by env.stream.uiState.collectSliceWithLifecycle { isInAppStreaming(it.streamState) }
    PageOver(
        page = active.takeIf { it.kind.isAside },
        sameWhen = { it.id },
        // A stream in a panel of its own leaves only a button in its tab.
        keysBack = streaming && under?.kind == TabKind.STREAM && env.treeState.streamSurface == StreamSurface.InTab,
        pageContent = { TabContent(it, env) },
    ) {
        if (under != null) TabContent(under, env)
    }
}

@Composable
fun TabContent(tab: ContentTab, env: TabEnv) {
    when (tab.kind) {
        TabKind.TERMINAL -> TerminalTabContent(tab, env)
        TabKind.FILES -> FilesTabContent(tab, env)
        TabKind.LOGS -> LogsTabContent(tab, env)
        TabKind.STREAM -> StreamTabContent(tab, env)
        TabKind.METRICS -> MetricsTabContent(tab, env)
        TabKind.ALERTS -> AlertsTabContent(env)
        TabKind.SNIPPETS -> SnippetsTabContent(env)
        TabKind.HOUSE -> HousePanel()
        TabKind.DESKTOP -> DesktopTabContent(tab, env)
        TabKind.MEDIA -> {
            val mediaHost = LocalEmbeddedMediaHost.current
            DisposableEffect(mediaHost) { onDispose { mediaHost.pauseVideo() } }
            MediaArea(
                host = mediaHost,
                state = EmbeddedMediaState(
                    placement = MediaPlacement.COMPACT,
                    hasVideo = mediaHost.hasVideo(),
                    // The tab is the whole page, so video plays in place and there is no larger place to move to.
                    canPlayVideo = true,
                    canResize = false,
                    onOpenSettings = { env.onOpenSettings(SettingsSection.MEDIA) },
                    onToggleExpand = {},
                ),
            )
        }
        TabKind.SETTINGS -> SettingsPanel(
            env.dashboard,
            env.stream,
            env.settings,
            closable = false,
            showProblem = settingsShowsProblemInline(env.settingsProblemInBanner),
        )
    }
}

@Composable
private fun TerminalTabContent(tab: ContentTab, env: TabEnv) {
    LaunchedEffect(tab.terminalTabId) {
        tab.terminalTabId?.let { env.terminal.showTab(it) }
    }
    TerminalScreen(viewModel = env.terminal, showTabBar = false)
}

/** The stream of Tree, in its tab or in a panel of its own. The PC is picked in the tree. */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
internal fun TreeStream(env: TabEnv) {
    CanOpenSettings(env.onOpenSettings) {
        StreamScreen(
            viewModel = env.stream,
            launchHosts = {
                rememberLaunchHosts(
                    env.stream,
                    env.dashboard,
                    env.monitoring,
                    pickHere = false,
                    onShowStream = env.onShowStream,
                )
            },
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/**
 * A tab can open without a press on it: with a stream of another window, or when Tree comes back. The tab of the PC
 * that was picked last and streams goes before the one that was open here: picking that one could end the stream.
 */
private fun TabEnv.pickPcOf(tab: ContentTab) {
    val hosts = dashboard.uiState.value.hosts
    val host = tab.streamPc(hosts) ?: return
    val now = stream.uiState.value
    val pickedStreams = now.streamState.isFromAnotherPcThan(host.ip) &&
        !now.streamState.isFromAnotherPcThan(now.config.hostIp)
    if (pickedStreams) {
        val address = now.config.hostIp
        onShowStream(hosts.firstOrNull { it.ip == address } ?: unlistedPc(address, now.hostName))
    } else {
        stream.selectHost(host)
    }
}

/**
 * The state of the stream as one line, or null when no session has run yet (a fresh surface must not look ended).
 * A real ended session keeps its target PC, session or error, so it still says "Ended".
 */
internal fun streamStateLine(state: StreamConnectionState): String? = when (state.status) {
    StreamConnectionStatus.Connected -> "Running"
    StreamConnectionStatus.Connecting -> "Connecting"
    StreamConnectionStatus.Pairing -> "Pairing"
    StreamConnectionStatus.Reconnecting -> "Reconnecting, try ${state.reconnectTry} of $MAX_RECONNECTS"
    StreamConnectionStatus.NotPaired -> "Not paired"
    StreamConnectionStatus.Error -> "Ended"
    StreamConnectionStatus.Disconnected ->
        if (state != StreamConnectionState()) "Ended" else null
}

@Composable
private fun StreamTabContent(tab: ContentTab, env: TabEnv) {
    LaunchedEffect(tab.id) { env.pickPcOf(tab) }
    val popOut = env.onToggleStreamPopOut
    val streamState by remember(env.stream) {
        env.stream.uiState.map { it.streamState }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = StreamConnectionState())
    val surface = env.treeState.streamSurface
    val popped = surface != StreamSurface.InTab
    if (popOut != null && popped) {
        val ownerSubject = surface.ownerSubject()
            ?: env.treeState.tabs.tabs.firstOrNull { it.id == surface.ownerTabId() }?.streamSubject()
            ?: tab.streamSubject()
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                "$ownerSubject is in its own window",
                style = MaterialTheme.typography.titleLarge,
                color = HelixText,
                textAlign = TextAlign.Center,
            )
            streamStateLine(streamState)?.let { line ->
                Text(
                    line,
                    style = MaterialTheme.typography.bodyMedium,
                    color = HelixTextSecondary,
                    textAlign = TextAlign.Center,
                )
            }
            HelixButton("Dock it back", { popOut(tab) }, variant = HelixButtonVariant.Secondary)
        }
    } else {
        Box(Modifier.fillMaxSize()) { TreeStream(env) }
    }
}

internal fun ContentTab.streamSubject(): String = title.substringAfter(" · ", title)

@Composable
private fun FilesTabContent(tab: ContentTab, env: TabEnv) {
    val hostId = tab.hostId ?: return
    val path = env.treeState.sftpPathByHost[hostId] ?: "/"
    val entries = env.treeState.sftpEntriesByHost[hostId].orEmpty()
    LaunchedEffect(tab.id) { env.tree.browse(hostId, path) }

    PanelPages(
        page = env.treeState.fileEdit?.takeIf { it.hostId == hostId },
        sameWhen = { it.path },
        pageContent = { FileViewer(it, env.tree::dismissFile) },
    ) {
        Box(Modifier.fillMaxSize().padding(12.dp)) {
            SftpFileManagerPanel(
                currentPath = path,
                entries = entries,
                onBrowse = { env.tree.browse(hostId, it) },
                onOpenFile = { env.tree.openFile(hostId, it) },
            )
        }
    }
}

/** Ordinary files in Tree are read-only, shown in a page over the file list. */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun FileViewer(edit: FileEdit, onClose: () -> Unit) {
    PanelPage(title = edit.name, onBack = onClose) {
        Column(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                edit.path,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            edit.lock?.let { Text(it.reason, style = MaterialTheme.typography.bodyMedium, color = HelixWarning) }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(CornerMedium))
                    .background(HelixPanel)
                    .padding(12.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                SelectionContainer {
                    Text(
                        text = edit.content,
                        color = HelixText,
                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    )
                }
            }
        }
    }
}

@Composable
private fun LogsTabContent(tab: ContentTab, env: TabEnv) {
    val hostId = tab.hostId ?: return
    val containerId = tab.containerId ?: return
    val logs = env.treeState.logsByTab[tab.id]
    LaunchedEffect(tab.id) { env.tree.refreshLogs(tab.id, hostId, containerId) }

    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(tab.title, style = MaterialTheme.typography.titleSmall, color = HelixText)
            if (logs?.isLoading == true) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = HelixAction)
            } else {
                IconButton(
                    onClick = { env.tree.refreshLogs(tab.id, hostId, containerId) },
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(HelixIcons.Refresh, contentDescription = "Refresh logs", modifier = Modifier.size(18.dp))
                }
            }
        }
        val scroll = rememberScrollState()
        LaunchedEffect(logs?.text) { scroll.scrollTo(scroll.maxValue) }
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(CornerMedium))
                .background(HelixPanel)
                .padding(10.dp)
                .verticalScroll(scroll),
        ) {
            val body = when {
                logs == null -> "Loading…"
                logs.error != null -> "Error: ${logs.error}"
                logs.text.isBlank() -> if (logs.isLoading) "Loading…" else "No logs available"
                else -> logs.text
            }
            Text(
                body,
                color = if (logs?.error != null) HelixError else HelixText,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 14.sp),
            )
        }
    }
}

@Composable
private fun MetricsTabContent(tab: ContentTab, env: TabEnv) {
    val hostId = tab.hostId ?: return
    val currentEnv by rememberUpdatedState(env)
    // Poll while the tab is on screen; the repositories own the actual fetch.
    LaunchedEffect(hostId) {
        var tick = 0
        while (true) {
            currentEnv.dashboard.refreshMetricsForHost(hostId)
            if (tick % 3 == 0 && currentEnv.dashboardState.hosts.isNotEmpty()) {
                currentEnv.monitoring?.refresh(
                    currentEnv.dashboardState.hosts,
                    currentEnv.dashboardState.wolDevices,
                )
            }
            tick++
            delay(10_000)
        }
    }
    val host = env.dashboardState.hosts.firstOrNull { it.id == hostId }
    val metrics: LiveHostMetrics? = env.dashboardState.liveMetrics[hostId]
    val promMetrics = host?.let { env.monitoringState.metricsForHost(it) }
    val cpuPercent = metrics?.cpuPercent ?: promMetrics?.cpuPercent
    val memoryPercent = metrics?.memoryPercent ?: promMetrics?.memoryPercent
    val memoryUsedBytes = metrics?.memoryUsedBytes ?: promMetrics?.memoryUsedBytes
    val diskPercent = metrics?.diskPercent ?: promMetrics?.diskPercent
    val diskUsedBytes = metrics?.diskUsedBytes ?: promMetrics?.diskUsedBytes
    val netRxBytesPerSec = metrics?.networkRxBytesPerSec ?: promMetrics?.networkRxBytesPerSec
    val netTxBytesPerSec = metrics?.networkTxBytesPerSec ?: promMetrics?.networkTxBytesPerSec

    Column(
        Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        host?.let {
            val resolvedStatus = resolveHostStatus(
                host = it,
                health = env.dashboardState.healthSummary,
                hostUpByKey = env.monitoringState.snapshot.hostUpByKey,
            )
            HostInfoCard(it, status = resolvedStatus)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MetricGaugeCard(
                "CPU",
                cpuPercent?.let { "${it.toInt()}%" } ?: "N/A",
                metrics?.cpuCores?.let { "$it cores" } ?: "Load",
                (cpuPercent ?: 0.0) / 100.0,
                HelixText,
                Modifier.weight(1f),
            )
            MetricGaugeCard(
                "Memory",
                memoryPercent?.let { "${it.toInt()}%" } ?: "N/A",
                memoryUsedBytes?.let { "${it / (1024 * 1024 * 1024)} GB" } ?: "RAM",
                (memoryPercent ?: 0.0) / 100.0,
                HelixText,
                Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MetricGaugeCard(
                "Disk",
                diskPercent?.let { "${it.toInt()}%" } ?: "N/A",
                diskUsedBytes?.let { "${it / (1024 * 1024 * 1024)} GB" } ?: "Storage",
                (diskPercent ?: 0.0) / 100.0,
                HelixText,
                Modifier.weight(1f),
            )
            MetricGaugeCard(
                "Network",
                netRxBytesPerSec?.let { "${it / 1024} KB/s" } ?: "0 KB/s",
                netTxBytesPerSec?.let { "Tx: ${it / 1024} KB/s" } ?: "Rx / Tx",
                0.5,
                HelixText,
                Modifier.weight(1f),
            )
        }
        if (host != null) {
            PrometheusHostMetricsSection(
                host = host,
                metrics = promMetrics,
                mergedLiveMetrics = metrics,
            )
        }
        if (!metrics?.topProcesses.isNullOrEmpty()) {
            Text("Top processes", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold))
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                border = HelixEdge.Tile,
                shape = RoundedCornerShape(CornerMedium),
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    metrics.topProcesses.take(5).forEach { proc ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                proc.name.ifBlank { proc.command ?: "process" },
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "CPU ${proc.cpuPercent?.toInt() ?: 0}% · RAM ${proc.memoryPercent?.toInt() ?: 0}%",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Host details from the Termix host record: status, address, port, user, OS, tags and notes. */
@Composable
private fun HostInfoCard(host: TermixHost, status: HostStatus = host.status) {
    val profile = host.effectiveHomelabProfile
    val statusColor = when (status) {
        HostStatus.ONLINE -> HelixHealthy
        HostStatus.OFFLINE -> HelixError
        HostStatus.DEGRADED, HostStatus.SLEEPING -> HelixWarning
        HostStatus.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val rows = listOfNotNull(
        "Status" to status.name.lowercase(),
        "Address" to "${host.displayAddress}:${host.port}",
        host.username?.takeIf { it.isNotBlank() }?.let { "User" to it },
        host.authType?.takeIf { it.isNotBlank() }?.let { "Auth" to it },
        (host.os ?: host.distro)?.takeIf { it.isNotBlank() }?.let { "OS" to it },
        host.folder?.takeIf { it.isNotBlank() }?.let { "Folder" to it },
        host.tags.takeIf { it.isNotEmpty() }?.let { "Tags" to it.joinToString(", ") },
        host.macAddress?.takeIf { it.isNotBlank() }?.let { "MAC" to it },
        profile?.let { "Role" to it.displayRole },
        (host.notes?.takeIf { it.isNotBlank() } ?: profile?.notes?.takeIf { it.isNotBlank() })?.let { "Notes" to it },
    )
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        border = HelixEdge.Tile,
        shape = RoundedCornerShape(CornerMedium),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                host.displayName,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = HelixText,
            )
            rows.forEach { (label, value) ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(64.dp),
                    )
                    Text(
                        value,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontWeight = if (label == "Status") FontWeight.SemiBold else FontWeight.Normal,
                        ),
                        color = if (label == "Status") statusColor else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun AlertsTabContent(env: TabEnv) {
    AlertList(
        state = env.monitoringState,
        hosts = env.dashboardState.hosts,
        onCheck = {
            val mon = env.monitoring
            if (mon != null && env.dashboardState.hosts.isNotEmpty()) {
                mon.refresh(env.dashboardState.hosts, env.dashboardState.wolDevices)
            } else {
                env.dashboard.refreshHomelabData(asked = false)
            }
        },
        onTryAgain = { env.monitoring?.retryLogins() },
        action = { _, host -> terminalAction(host, env.onOpenHostTerminal) },
        modifier = Modifier.padding(horizontal = 24.dp),
    )
}
