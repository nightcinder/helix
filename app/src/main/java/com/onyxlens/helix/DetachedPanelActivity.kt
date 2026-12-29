package com.onyxlens.helix

import android.content.Context
import android.content.Intent
import android.graphics.Color.TRANSPARENT
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.onyxlens.helix.core.model.StreamConnectionState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.onyxlens.helix.ui.panels.PanelNavState
import com.onyxlens.helix.ui.panels.RightWingPanel
import com.onyxlens.helix.ui.parts.HelixMenuHost
import com.onyxlens.helix.ui.parts.PageOver
import com.onyxlens.helix.ui.settings.CanOpenSettings
import com.onyxlens.helix.ui.settings.ForgetAtSignOut
import com.onyxlens.helix.ui.settings.LocalWindowSettings
import com.onyxlens.helix.ui.settings.SettingsPanel
import com.onyxlens.helix.ui.settings.SettingsState
import com.onyxlens.helix.ui.settings.rememberWindowSettings
import com.onyxlens.helix.ui.state.MonitoringViewModel
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import com.onyxlens.helix.ui.stream.isInAppStreaming
import com.onyxlens.helix.ui.stream.rememberLaunchHosts
import com.onyxlens.helix.ui.tailnet.LocalTailnetStatus
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonVariant
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTheme
import com.onyxlens.helix.ui.workspace.WorkspaceLinks
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.onyxlens.helix.di.AppContainer
import com.onyxlens.helix.di.endSignedInSession
import com.onyxlens.helix.di.houseViewModel
import com.onyxlens.helix.spatial.DisplayRefreshRatePolicy
import com.onyxlens.helix.spatial.preferredWindowFrameRate
import com.onyxlens.helix.ui.house.LocalHouse
import com.onyxlens.helix.ui.house.LocalHouseEnabled
import com.onyxlens.helix.ui.layout.CockpitLayoutMode
import com.onyxlens.helix.ui.layout.LocalCockpitLayoutManager
import com.onyxlens.helix.ui.panels.LocalNetworkLocation
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.DetachedStreamWindow
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.TreeViewModel
import com.onyxlens.helix.ui.stream.StreamScreen
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.terminal.TerminalScreen
import com.onyxlens.helix.ui.tailnet.TailnetLoginPrompt
import com.onyxlens.helix.ui.tree.DetachedTreeWorkspace
import com.onyxlens.helix.ui.tree.streamStateLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Dedicated standard-launch activity for detached Home Space multi-window panels
 * (Terminal or XPipe Workspace), sharing the active [AppContainer] session state.
 */
class DetachedPanelActivity : ComponentActivity() {

    private var terminalViewModel: TerminalViewModel? = null
    private var appContainer: AppContainer? = null
    private var panelId: String = PANEL_TERMINAL
    private var streamWindowId: Long? = null
    private var preferredComposeFrameRateHz by mutableStateOf<Float?>(null)

    private fun refreshWindowFrameRate(container: AppContainer) {
        lifecycleScope.launch {
            val backend = withContext(Dispatchers.IO) {
                container.displayBackendDetector.detect()
            }
            preferredComposeFrameRateHz = DisplayRefreshRatePolicy.applyWindowRefreshRate(
                activity = this@DetachedPanelActivity,
                backend = backend,
            )
        }
    }

    override fun onResume() {
        super.onResume()
        appContainer?.let(::refreshWindowFrameRate)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Only the focused window may resize the shared terminal tabs.
        terminalViewModel?.setWindowFocused(hasFocus)
    }

    override fun onDestroy() {
        if (panelId == PANEL_STREAM && isFinishing) {
            streamWindowId?.let { DetachedStreamWindow.closed(it) }
        }
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        streamWindowId?.let { outState.putLong(STATE_STREAM_WINDOW_ID, it) }
    }

    @Suppress("CyclomaticComplexMethod", "LongMethod") // Window setup wires the shared view models in one place.
    override fun onCreate(savedInstanceState: Bundle?) {
        // Helix is always dark, so the status bar icons are always light, also when the phone uses a light theme.
        enableEdgeToEdge(SystemBarStyle.dark(TRANSPARENT), SystemBarStyle.dark(TRANSPARENT))
        super.onCreate(savedInstanceState)

        val helixApp = application as HelixApp
        val container = helixApp.getOrCreateContainer { app ->
            AppContainer.create(app)
        }
        appContainer = container
        refreshWindowFrameRate(container)

        panelId = intent?.getStringExtra(EXTRA_HELIX_PANEL_ID) ?: PANEL_TERMINAL
        val savedStreamWindowId = savedInstanceState
            ?.takeIf { it.containsKey(STATE_STREAM_WINDOW_ID) }
            ?.getLong(STATE_STREAM_WINDOW_ID)
        streamWindowId = if (panelId == PANEL_STREAM) {
            DetachedStreamWindow.attach(savedStreamWindowId)
        } else {
            null
        }

        val dashboardViewModel = ViewModelProvider(
            this,
            DashboardViewModel.provideFactory(
                authManager = container.authManager,
                repository = container.homelabRepository,
                displayBackendDetector = container.displayBackendDetector,
                monitoringRepository = container.monitoringRepository,
                onSignOut = container::endSignedInSession,
            ),
        )[DashboardViewModel::class.java]

        val terminalViewModel = ViewModelProvider(
            this,
            TerminalViewModel.provideFactory(
                transport = container.terminalTransport,
                workspaceRepo = container.workspaceTreeRepository,
            ),
        )[TerminalViewModel::class.java]
        // Starts unfocused; onWindowFocusChanged flips it once the window actually has focus.
        terminalViewModel.setWindowFocused(false)
        this.terminalViewModel = terminalViewModel

        val workspaceViewModel = ViewModelProvider(
            this,
            WorkspaceViewModel.provideFactory(
                workspaceRepo = container.workspaceTreeRepository,
            ),
        )[WorkspaceViewModel::class.java]

        // The stream client lives in the shared AppContainer, so a detached stream window
        // shows the same session as the main window (one session, last attached surface renders).
        val streamViewModel = ViewModelProvider(
            this,
            StreamViewModel.provideFactory(
                streamClient = container.moonlightStreamClient,
                clipboardBridge = container.clipboardBridge,
            ),
        )[StreamViewModel::class.java]

        val monitoringViewModel = ViewModelProvider(
            this,
            MonitoringViewModel.provideFactory(container.monitoringRepository),
        )[MonitoringViewModel::class.java]

        val treeViewModel = ViewModelProvider(
            this,
            TreeViewModel.provideFactory(
                workspaceRepo = container.workspaceTreeRepository,
            ),
        )[TreeViewModel::class.java]

        val houseViewModel = container.houseViewModel(this)

        setContent {
            HelixTheme {
                TailnetLoginPrompt(container.tailnetStatus, container.moonlightStreamClient.state)
                val isActivelyStreaming by remember(streamViewModel, panelId) {
                    streamViewModel.uiState.map { ui ->
                        panelId == PANEL_STREAM &&
                            isInAppStreaming(ui.streamState)
                    }.distinctUntilChanged()
                }.collectAsStateWithLifecycle(initialValue = false)
                val streamState by streamViewModel.uiState.collectSliceWithLifecycle { it.streamState }

                val isAuthenticated by dashboardViewModel.uiState.collectSliceWithLifecycle {
                    it.authState.isAuthenticated
                }
                var wasAuthenticated by remember { mutableStateOf(false) }
                LaunchedEffect(isAuthenticated) {
                    if (isAuthenticated) wasAuthenticated = true else if (wasAuthenticated) finish()
                }
                val settings = rememberWindowSettings()
                DetachedStreamCloseGuard(settings, streamWindowId) { finish() }
                ForgetAtSignOut(settings, isAuthenticated)
                val title = when (panelId) {
                    PANEL_WORKSPACE -> "HELIX · WORKSPACE"
                    PANEL_STREAM -> "HELIX · STREAM"
                    else -> "HELIX · TERMINAL"
                }

                CompositionLocalProvider(
                    LocalCockpitLayoutManager provides container.cockpitLayoutManager,
                    LocalNetworkLocation provides container.networkLocation,
                    LocalTailnetStatus provides container.tailnetStatus,
                    LocalHouseEnabled provides container.houseEnabled,
                    LocalHouse provides houseViewModel,
                    LocalWindowSettings provides settings,
                ) {
                    HelixMenuHost(Modifier.preferredWindowFrameRate(preferredComposeFrameRateHz).fillMaxSize()) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        if (!isActivelyStreaming || panelId == PANEL_STREAM) {
                            DetachedPanelHeader(
                                title = title,
                                streamState = if (panelId == PANEL_STREAM) streamState else null,
                                settings = settings,
                                onFinish = { finish() },
                            )
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                        ) {
                            when (panelId) {
                                PANEL_WORKSPACE -> {
                                    val layoutMode by container.cockpitLayoutManager.mode
                                        .collectAsStateWithLifecycle()
                                    if (layoutMode == CockpitLayoutMode.TREE) {
                                        DetachedTreeWorkspace(
                                            dashboardViewModel = dashboardViewModel,
                                            terminalViewModel = terminalViewModel,
                                            streamViewModel = streamViewModel,
                                            treeViewModel = treeViewModel,
                                            monitoringViewModel = monitoringViewModel,
                                        )
                                    } else {
                                        WithSettings(settings, streamViewModel, dashboardViewModel) {
                                            DetachedWorkspace(
                                                dashboardViewModel = dashboardViewModel,
                                                workspaceViewModel = workspaceViewModel,
                                                monitoringViewModel = monitoringViewModel,
                                                terminalViewModel = terminalViewModel,
                                            )
                                        }
                                    }
                                }

                                PANEL_STREAM -> if (isAuthenticated) {
                                    WithSettings(settings, streamViewModel, dashboardViewModel, isActivelyStreaming) {
                                        CanOpenSettings(settings::open) {
                                            StreamScreen(
                                                viewModel = streamViewModel,
                                                launchHosts = {
                                                    rememberLaunchHosts(
                                                        streamViewModel,
                                                        dashboardViewModel,
                                                        monitoringViewModel,
                                                        pickHere = true,
                                                    )
                                                },
                                            )
                                        }
                                    }
                                } else {
                                    Text(
                                        text = "Sign in in the main window of Helix.",
                                        color = HelixText,
                                        modifier = Modifier.align(Alignment.Center),
                                    )
                                }

                                else -> TerminalScreen(
                                    viewModel = terminalViewModel,
                                )
                            }
                        }
                    }
                    }
                }
            }
        }
    }

    companion object {
        const val EXTRA_HELIX_PANEL_ID = "helix_panel_id"
        const val PANEL_TERMINAL = "terminal"
        const val PANEL_WORKSPACE = "workspace"
        const val PANEL_STREAM = "stream"
        private const val STATE_STREAM_WINDOW_ID = "helix_stream_window_id"

        /**
         * Opens [panelId] as its own top-level window. In Android XR Home Space each task is a
         * separate system panel; MULTIPLE_TASK lets the same panel id open more than once.
         */
        fun launch(context: Context, panelId: String) {
            val intent = Intent(context, DetachedPanelActivity::class.java).apply {
                putExtra(EXTRA_HELIX_PANEL_ID, panelId)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                    Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT
            }
            context.startActivity(intent)
        }
    }
}

/**
 * Header of a detached panel window. Every close path answers the window's own Settings guard, so unsaved Settings
 * text is never lost without the Leave question.
 */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
internal fun DetachedPanelHeader(
    title: String,
    streamState: StreamConnectionState?,
    settings: SettingsState,
    onFinish: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = HelixText,
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.titleSmall,
                )
                streamState?.let { state ->
                    streamStateLine(state)?.let { line ->
                        Text(
                            text = line,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (streamState != null) {
                    HelixButton(
                        label = "Dock it back",
                        onClick = { settings.leave(onFinish) },
                        variant = HelixButtonVariant.Secondary,
                    )
                }
                IconButton(onClick = { settings.leave(onFinish) }) {
                    Icon(
                        imageVector = HelixIcons.Close,
                        contentDescription = "Close Window",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/**
 * Runs a close requested by the main Tree window for this detached stream window through its settings guard once.
 * The last handled sequence survives Activity recreation, so an answered request never asks again by itself.
 */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
internal fun DetachedStreamCloseGuard(settings: SettingsState, windowId: Long?, onFinish: () -> Unit) {
    if (windowId == null) return
    val request by DetachedStreamWindow.closeRequests.collectAsStateWithLifecycle()
    var handledSequence by rememberSaveable(windowId) { mutableStateOf(0L) }
    LaunchedEffect(request.sequence, request.windowId, windowId) {
        if (request.windowId == windowId && request.sequence != handledSequence) {
            handledSequence = request.sequence
            settings.leave(onFinish)
        }
    }
}

/** A window of its own, with the settings of that window over its [content]. */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
internal fun WithSettings(
    settings: SettingsState,
    streamViewModel: StreamViewModel,
    dashboardViewModel: DashboardViewModel,
    pictureUnder: Boolean = false,
    content: @Composable () -> Unit,
) {
    PageOver(
        page = settings.takeIf { it.isOpen },
        sameWhen = { it },
        keysBack = pictureUnder,
        pageContent = { SettingsPanel(dashboardViewModel, streamViewModel, it) },
        content = content,
    )
}

/** Workspace in a window of its own. A console or a terminal opens as a tab in the shared terminal. */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun DetachedWorkspace(
    dashboardViewModel: DashboardViewModel,
    workspaceViewModel: WorkspaceViewModel,
    monitoringViewModel: MonitoringViewModel,
    terminalViewModel: TerminalViewModel,
) {
    var nav by remember { mutableStateOf(PanelNavState()) }
    RightWingPanel(
        nav = nav,
        onNavChange = { nav = it },
        dashboardViewModel = dashboardViewModel,
        workspaceViewModel = workspaceViewModel,
        monitoringViewModel = monitoringViewModel,
        links = WorkspaceLinks(
            openConsole = terminalViewModel::openDockerConsoleTab,
            openTerminal = terminalViewModel::openHostSshTab,
        ),
    )
}
