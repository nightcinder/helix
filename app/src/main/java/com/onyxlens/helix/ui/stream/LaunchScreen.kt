@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.stream

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.onyxlens.helix.ui.parts.HelixMenu
import com.onyxlens.helix.ui.parts.HelixMenuItem
import com.onyxlens.helix.ui.state.AppListStatus
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.StreamViewportState
import com.onyxlens.helix.ui.state.TrackRecomposition
import com.onyxlens.helix.ui.theme.CornerMedium
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonVariant
import com.onyxlens.helix.ui.theme.HelixDivider
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixSelected
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import com.onyxlens.helix.ui.theme.HelixTextStrong

/** Below this width a long PC name gets the smaller heading. */
private val NarrowWidth = 480.dp

/** The letters of a PIN stand apart, because somebody copies them one by one. */
private val PinSpacing = 0.16.em

/**
 * What the black area shows while no picture is there: the PC, its app and Start, or how far a stream has got and
 * what went wrong.
 */
@Composable
internal fun LaunchScreen(
    viewModel: StreamViewModel,
    uiState: StreamViewportState,
    hosts: LaunchHosts,
    away: Boolean,
    onOpenSettings: () -> Unit,
    focus: StreamFocus,
    modifier: Modifier = Modifier,
) {
    TrackRecomposition("StreamLaunchCard")
    // The question belongs to one PC and one app: picking another one takes it back.
    var asked by remember(uiState.config.hostIp, uiState.config.appId) { mutableStateOf(false) }
    val view = launchView(uiState, hosts, askedAboutApp = asked, away = away)
    val start: () -> Unit = {
        focus.takeForStream()
        val current = launchHost(uiState, hosts)
        when {
            view is LaunchView.Ready && view.wakeFirst && current != null -> hosts.onWake(current.host)
            view is LaunchView.Ready && otherAppRunning(uiState) -> asked = true
            else -> viewModel.connect()
        }
    }
    // A wake leads to a picture as well, from every button that sends one.
    val wakingHosts = remember(hosts, focus) {
        hosts.copy(
            onWake = { host ->
                focus.takeForStream()
                hosts.onWake(host)
            },
        )
    }
    val enterStarts = view is LaunchView.Ready || view is LaunchView.Failed

    BoxWithConstraints(modifier = modifier.fillMaxSize().background(Color.Black)) {
        val narrow = maxWidth < NarrowWidth
        Column(
            modifier = Modifier
                .fillMaxSize()
                .onKeyEvent { event -> (enterStarts && event.isEnterPress()).also { if (it) start() } }
                .focusRequester(focus.launchScreen)
                .focusable()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(28.dp, Alignment.CenterVertically),
        ) {
            val actions = LaunchActions(
                start,
                onOpenSettings,
                answered = { asked = false },
                takeFocus = focus::takeForStream,
            )
            LaunchContent(view, viewModel, uiState, wakingHosts, actions, narrow)
        }
        // In here with the Column: BoxWithConstraints composes its content later than what is around it, and a request
        // that comes before the Column exists is lost.
        // Not while this fades out over the picture, which has the focus by then.
        LaunchedEffect(enterStarts) { if (!isInAppStreaming(uiState.streamState)) focus.offerToLaunchScreen() }
    }
}

/** What the buttons of the launch screen do besides calling the view model. */
@Immutable
internal class LaunchActions(
    val start: () -> Unit,
    val openSettings: () -> Unit,
    /** The question about the running app has its answer. */
    val answered: () -> Unit,
    /** A press leads to a picture without [start]: the keys are for the stream from here on. */
    val takeFocus: () -> Unit,
)

@Composable
private fun LaunchContent(
    view: LaunchView,
    viewModel: StreamViewModel,
    uiState: StreamViewportState,
    hosts: LaunchHosts,
    actions: LaunchActions,
    narrow: Boolean,
) {
    val sessionHost = sessionHostName(uiState, hosts)
    when (view) {
        is LaunchView.NoHosts -> NoHosts(view, hosts.onRefresh)
        is LaunchView.ChooseHost -> ChooseHost(hosts, viewModel::selectHost)
        is LaunchView.Ready -> Ready(viewModel, uiState, hosts, view, actions, narrow)
        is LaunchView.NoApps -> NoApps(viewModel, uiState, hosts, view)
        is LaunchView.AppRunning -> AppRunning(viewModel, uiState, hosts, view, actions)
        is LaunchView.Waking -> Waking(view, viewModel::disconnect)
        is LaunchView.NotAwake ->
            NotAwake(view, launchHost(uiState, hosts)?.host, hosts, actions.start, viewModel::dismissError)
        is LaunchView.Pairing -> Pairing(view, sessionHost, viewModel::cancelPairing)
        is LaunchView.Connecting -> Connecting(view, sessionHost, narrow, viewModel::disconnect)
        is LaunchView.Reconnecting -> Reconnecting(sessionHost, viewModel::disconnect)
        is LaunchView.SignIn -> SignIn(view, actions.start, viewModel::dismissError)
        is LaunchView.Failed -> Failed(viewModel, uiState, hosts, view, actions)
    }
}

private val ENTER_KEYS = setOf(Key.Enter, Key.NumPadEnter)

private fun KeyEvent.isEnterPress(): Boolean =
    key in ENTER_KEYS && type == KeyEventType.KeyDown && nativeKeyEvent.repeatCount == 0

@Composable
private fun Ready(
    viewModel: StreamViewModel,
    uiState: StreamViewportState,
    hosts: LaunchHosts,
    view: LaunchView.Ready,
    actions: LaunchActions,
    narrow: Boolean,
) {
    val current = launchHost(uiState, hosts)
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HostName(current?.host?.displayName ?: uiState.hostName.orEmpty(), narrow)
        AppMenu(viewModel, uiState)
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BigButton(if (view.wakeFirst) "Wake and start" else "Start", actions.start)
        if (view.hint != null) Quiet(view.hint)
    }
    HostRow(hosts, current?.host?.id, viewModel::selectHost) {
        IconButton(onClick = actions.openSettings, modifier = Modifier.size(48.dp)) {
            Icon(
                HelixIcons.Settings,
                contentDescription = "Stream settings",
                tint = HelixTextSecondary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** The app that Start opens. Its menu holds the PC's apps and reads them again. */
@Composable
private fun AppMenu(viewModel: StreamViewModel, uiState: StreamViewportState) {
    var open by remember { mutableStateOf(false) }
    // The list is only called up to date when it was read while this menu is open.
    var refreshed by remember(open) { mutableStateOf(false) }
    val picker = uiState.appPicker
    val app = uiState.config.appTitle
    Box {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(CornerMedium))
                .clickable(role = Role.DropdownList) {
                    open = true
                    if (picker.status == AppListStatus.Idle) viewModel.refreshApps()
                }
                .heightIn(min = 48.dp)
                .padding(start = 16.dp, end = 12.dp)
                .semantics { contentDescription = "App: $app" },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                app,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = MaterialTheme.typography.bodyLarge.fontWeight,
                color = HelixTextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Icon(HelixIcons.ChevronDown, null, tint = HelixTextSecondary, modifier = Modifier.size(18.dp))
        }
        HelixMenu(expanded = open, onDismiss = { open = false }) {
            picker.apps.forEach { entry ->
                HelixMenuItem(
                    label = entry.title,
                    onClick = {
                        open = false
                        viewModel.selectApp(entry)
                    },
                    modifier = if (entry.id == uiState.config.appId) SelectedRow else Modifier,
                    trailing = if (entry.id == picker.catalog?.currentGame) {
                        { Quiet("Running", Modifier.padding(end = 12.dp)) }
                    } else {
                        null
                    },
                )
            }
            if (picker.apps.isNotEmpty()) HorizontalDivider(color = HelixDivider)
            HelixMenuItem(
                label = refreshLabel(picker.status, refreshed),
                detail = picker.message,
                enabled = picker.status != AppListStatus.Loading,
                onClick = {
                    refreshed = true
                    viewModel.refreshApps()
                },
            )
        }
    }
}

private val SelectedRow = Modifier.clip(RoundedCornerShape(CornerMedium)).background(HelixSelected)

internal fun refreshLabel(status: AppListStatus, refreshed: Boolean): String = when {
    status == AppListStatus.Loading -> "Refreshing"
    refreshed && status == AppListStatus.Loaded -> "Up to date"
    else -> "Refresh the list"
}

@Composable
private fun Pairing(view: LaunchView.Pairing, name: String, onCancel: () -> Unit) {
    Text(
        "Type this PIN on $name",
        style = MaterialTheme.typography.titleLarge,
        color = HelixTextStrong,
        textAlign = TextAlign.Center,
        modifier = Modifier.semantics { heading() },
    )
    Text(view.pin, style = MaterialTheme.typography.displayLarge.copy(letterSpacing = PinSpacing), color = HelixText)
    HelixButton("Cancel", onCancel, variant = HelixButtonVariant.Secondary)
}

@Composable
private fun Connecting(
    view: LaunchView.Connecting,
    name: String,
    narrow: Boolean,
    onCancel: () -> Unit,
) {
    HostName(name, narrow)
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BigButton("Connecting", onClick = {}, pending = true)
        if (view.stage != null) Quiet(view.stage)
    }
    HelixButton("Cancel", onCancel, variant = HelixButtonVariant.Secondary)
}

@Composable
private fun Reconnecting(name: String, onStop: () -> Unit) {
    Message("Reconnecting to $name", "The picture stopped.")
    HelixButton("Stop", onStop, variant = HelixButtonVariant.Secondary)
}
