@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.stream

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.StreamViewportState
import com.onyxlens.helix.ui.theme.HelixAction
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonVariant
import com.onyxlens.helix.ui.theme.HelixMeter

private val BarWidth = 280.dp

@Composable
internal fun NoHosts(view: LaunchView.NoHosts, onRefresh: () -> Unit) {
    when {
        view.loading -> Message("Looking for your PCs", "Helix gets them from Termix.")
        view.failed -> Message("No PCs to stream from", "Termix did not send its list.")
        else -> Message("No PCs to stream from", "Helix gets its PCs from Termix.")
    }
    HelixButton("Refresh", onRefresh, variant = HelixButtonVariant.Secondary, pending = view.loading)
}

@Composable
internal fun ChooseHost(hosts: LaunchHosts, onPick: (TermixHost) -> Unit) {
    Message("Choose a PC", if (hosts.pickHere) null else "Pick one from your hosts to stream it.")
    if (hosts.pickHere) HostRow(hosts, selectedId = null, onPick = onPick)
}

@Composable
internal fun NoApps(
    viewModel: StreamViewModel,
    uiState: StreamViewportState,
    hosts: LaunchHosts,
    view: LaunchView.NoApps,
) {
    val host = launchHost(uiState, hosts)?.host
    Message(
        "${host?.displayName ?: uiState.hostName} lists no apps",
        "Check the app list in Sunshine or Vibepollo.",
    )
    HelixButton(
        "Try again",
        {
            viewModel.dismissError()
            viewModel.refreshApps()
        },
        variant = HelixButtonVariant.Secondary,
        pending = view.loading,
    )
    if (hosts.pickHere) HostRow(hosts, host?.id, viewModel::selectHost)
}

/** Two different things to do with a PC that is busy, and a way out of both. */
@Composable
internal fun AppRunning(
    viewModel: StreamViewModel,
    uiState: StreamViewportState,
    hosts: LaunchHosts,
    view: LaunchView.AppRunning,
    actions: LaunchActions,
) {
    val name = launchHost(uiState, hosts)?.host?.displayName ?: uiState.hostName
    val answer: (() -> Unit) -> Unit = { action ->
        actions.answered()
        action()
    }
    val startWith: (() -> Unit) -> Unit = { action ->
        actions.takeFocus()
        answer(action)
    }
    Message("${view.title ?: "Another app"} is running on $name", view.failed?.title, view.failed?.detail)
    if (view.title != null) BigButton("Resume ${view.title}", { startWith(viewModel::resumeRunningApp) })
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HelixButton(
            "Close it and open ${uiState.config.appTitle}",
            { startWith(viewModel::closeRunningAppAndStart) },
            variant = HelixButtonVariant.Secondary,
        )
        HelixButton("Cancel", { answer(viewModel::dismissError) }, variant = HelixButtonVariant.Tertiary)
    }
}

/**
 * The sign-in happens in a browser: from here, from the question the app itself asks, or on another device. So the way
 * back to the stream is always there, and the buttons keep their places under a double tap.
 */
@Composable
internal fun SignIn(view: LaunchView.SignIn, onTryAgain: () -> Unit, onNotNow: () -> Unit) {
    val browser = LocalUriHandler.current
    var noBrowser by remember(view.url) { mutableStateOf(false) }
    val openPage: () -> Unit = {
        // Nothing can open the page on a device without a browser: the handler throws then.
        noBrowser = runCatching { browser.openUri(view.url) }.isFailure
    }
    Message(
        "Tailscale needs you",
        if (noBrowser) {
            "No browser here can open the sign-in. Open this page on another device, then start again: ${view.url}"
        } else {
            "Sign in once so Helix can reach home from here. Then start again."
        },
    )
    BigButton("Open sign-in", openPage)
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HelixButton("Start again", onTryAgain, variant = HelixButtonVariant.Secondary)
        HelixButton("Not now", onNotNow, variant = HelixButtonVariant.Tertiary)
    }
}

@Composable
internal fun Failed(
    viewModel: StreamViewModel,
    uiState: StreamViewportState,
    hosts: LaunchHosts,
    view: LaunchView.Failed,
    actions: LaunchActions,
) {
    val host = launchHost(uiState, hosts)
    Message(view.copy.title, view.copy.detail, view.copy.technical)
    BigButton(view.copy.retry, actions.start)
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (view.copy.offerWake && host != null) {
            HelixButton("Wake it", { hosts.onWake(host.host) }, variant = HelixButtonVariant.Secondary)
        }
        HelixButton("Stream settings", actions.openSettings, variant = HelixButtonVariant.Secondary)
    }
    // The other PCs stay in reach when this one cannot be streamed from.
    if (hosts.pickHere) HostRow(hosts, host?.host?.id, viewModel::selectHost)
}

/** A PC wakes up. The bar is the waiting time, not the PC: nobody can tell how far a PC has got. */
@Composable
internal fun Waking(view: LaunchView.Waking, onCancel: () -> Unit) {
    Message(view.title, view.detail)
    HelixMeter({ view.progress }, HelixAction, Modifier.width(BarWidth).height(4.dp))
    HelixButton("Cancel", onCancel, variant = HelixButtonVariant.Secondary)
}

/** A PC can be on although it looks down, so a wake that failed is never the only way to its stream. */
@Composable
internal fun NotAwake(
    view: LaunchView.NotAwake,
    host: TermixHost?,
    hosts: LaunchHosts,
    onStart: () -> Unit,
    onNotNow: () -> Unit,
) {
    Message(view.title, view.detail, view.technical)
    if (host != null) BigButton("Try again", { hosts.onWake(host) })
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HelixButton("Start without waking", onStart, variant = HelixButtonVariant.Secondary)
        HelixButton("Not now", onNotNow, variant = HelixButtonVariant.Tertiary)
    }
}
