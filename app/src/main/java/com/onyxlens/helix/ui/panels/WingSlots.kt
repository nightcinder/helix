@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.panels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.ui.cockpit.EmbeddedMediaHost
import com.onyxlens.helix.ui.cockpit.EmbeddedMediaState
import com.onyxlens.helix.ui.cockpit.MediaPlacement
import com.onyxlens.helix.ui.desktop.DesktopSessionContent
import com.onyxlens.helix.ui.parts.HelixTabs
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.DesktopViewModel
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonSize
import com.onyxlens.helix.ui.theme.HelixButtonVariant
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary

/** The host whose Selkies desktop is opened as the Edge panel. Prefer one named for Edge, else the first one on. */
internal fun edgeDesktopHost(hosts: List<TermixHost>): TermixHost? {
    val capable = hosts.filter { it.offersDesktop && it.id > 0L }
    return capable.firstOrNull { host ->
        host.name.contains("edge", ignoreCase = true) ||
            host.displayName.contains("edge", ignoreCase = true) ||
            host.hostname?.contains("edge", ignoreCase = true) == true
    } ?: capable.firstOrNull()
}

/**
 * Opens [host]'s desktop in the main area and returns any Edge wing to its default content, so one desktop session
 * is shown once and closing the main viewer never closes a live wing viewer.
 */
internal fun openDesktopInCentre(
    nav: PanelNavState,
    host: TermixHost,
    desktopViewModel: DesktopViewModel,
): PanelNavState {
    desktopViewModel.open(host)
    return nav.closeSlot(WingSlot.EDGE)
}

/** A wing's own top bar: the options this panel slot can show. */
@Composable
fun WingHeader(
    choices: List<WingChoice>,
    selected: WingChoice,
    onSelect: (WingChoice) -> Unit,
    modifier: Modifier = Modifier,
) {
    val index = choices.indexOf(selected).takeIf { it >= 0 } ?: 0
    HelixTabs(
        labels = choices.map { it.label },
        selectedIndex = index,
        onSelect = { onSelect(choices[it]) },
        modifier = modifier.padding(8.dp),
    )
}

/** A media panel inside a wing slot. It fills the slot and has no separate resize target. */
@Composable
fun SlotMediaPanel(
    host: EmbeddedMediaHost,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val available = host.isAvailable()
    if (!available) {
        SlotUnavailable(
            title = "Media is not available",
            reason = "No media source is available on this device.",
            modifier = modifier,
        )
        return
    }
    DisposableEffect(host) { onDispose { host.pauseVideo() } }
    MediaArea(
        host = host,
        state = EmbeddedMediaState(
            placement = MediaPlacement.COMPACT,
            hasVideo = host.hasVideo(),
            canPlayVideo = true,
            canResize = false,
            onOpenSettings = onOpenSettings,
            onToggleExpand = {},
        ),
        modifier = modifier,
    )
}

/** An Edge (Selkies desktop) panel inside a wing slot, with a clear launch state when it is not available. */
@Composable
fun SlotEdgePanel(
    dashboardViewModel: DashboardViewModel,
    desktopViewModel: DesktopViewModel?,
    modifier: Modifier = Modifier,
) {
    val hosts by dashboardViewModel.uiState.collectSliceWithLifecycle { it.hosts }
    val loading by dashboardViewModel.uiState.collectSliceWithLifecycle { it.isLoading }
    val host = remember(hosts) { edgeDesktopHost(hosts) }
    when {
        desktopViewModel == null -> SlotUnavailable(
            title = "Edge is not available",
            reason = "This window has no desktop viewer.",
            modifier = modifier,
        )
        host == null && hosts.isEmpty() && loading -> SlotUnavailable(
            title = "Checking for Edge",
            reason = "Waiting for Termix to send its hosts.",
            modifier = modifier,
        )
        host == null -> SlotUnavailable(
            title = "Edge is not available",
            reason = "No Termix host has the desktop plugin turned on.",
            modifier = modifier,
        )
        else -> EdgeSession(host, desktopViewModel, modifier)
    }
}

@Composable
private fun EdgeSession(host: TermixHost, viewModel: DesktopViewModel, modifier: Modifier) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val session = state.session(host.id)
    val activeInCentre = state.activeHostId == host.id
    LaunchedEffect(host.id) {
        // A desktop already in the centre moves into this wing, so the centre returns to the stream.
        if (viewModel.uiState.value.activeHostId == host.id) viewModel.deactivate()
        viewModel.open(host, takeMainArea = false)
    }
    if (session != null && activeInCentre) {
        SlotUnavailable(
            title = "Desktop is open in the main area",
            reason = "Close it there to open Edge in this wing.",
            modifier = modifier,
        )
        return
    }
    if (session != null) {
        DesktopSessionContent(
            session = session,
            onClose = { viewModel.close(host.id) },
            onRetry = { viewModel.retry(host.id) },
            onReload = { viewModel.reload(host.id) },
            onSignInAgain = { viewModel.signInAgain(host.id) },
            onRendererGone = viewModel::rendererDied,
            onPageFailed = viewModel::pageFailed,
            modifier = modifier,
        )
        return
    }
    Box(modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "Edge · ${host.displayName}",
                style = MaterialTheme.typography.titleMedium,
                color = HelixText,
                textAlign = TextAlign.Center,
            )
            HelixButton(
                label = "Launch Edge",
                onClick = { viewModel.open(host, takeMainArea = false) },
                variant = HelixButtonVariant.Primary,
                size = HelixButtonSize.Medium,
            )
        }
    }
}

/** A clear state for a panel slot that has nothing to show, instead of an empty or stuck panel. */
@Composable
fun SlotUnavailable(title: String, reason: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                color = HelixText,
                textAlign = TextAlign.Center,
            )
            Text(
                reason,
                style = MaterialTheme.typography.bodyLarge,
                color = HelixTextSecondary,
                textAlign = TextAlign.Center,
            )
        }
    }
}
