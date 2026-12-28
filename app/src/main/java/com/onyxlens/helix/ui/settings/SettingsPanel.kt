@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onyxlens.helix.BuildConfig
import com.onyxlens.helix.ui.layout.CockpitLayoutMode
import com.onyxlens.helix.ui.layout.LocalCockpitLayoutManager
import com.onyxlens.helix.ui.parts.RailItem
import com.onyxlens.helix.ui.spotify.LocalSpotifyViewModel
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import com.onyxlens.helix.ui.tailnet.LocalTailnetStatus

/**
 * Settings inside a panel. Closing them shows again what they covered; where they are a tab of their own [closable] is
 * false, because the tab has the way out.
 */
@Composable
fun SettingsPanel(
    dashboardViewModel: DashboardViewModel,
    streamViewModel: StreamViewModel,
    state: SettingsState,
    modifier: Modifier = Modifier,
    closable: Boolean = true,
    showProblem: Boolean = true,
) {
    val account by dashboardViewModel.uiState.collectSliceWithLifecycle { it.authState }
    val problem by dashboardViewModel.uiState.collectSliceWithLifecycle { it.errorMessage }
    val stream by streamViewModel.uiState.collectSliceWithLifecycle { it.toViewportState() }
    val spotify = LocalSpotifyViewModel.current
    val spotifyAuth = spotify?.uiState?.collectSliceWithLifecycle { it.auth }?.value
    val spotifyOverride = spotify?.uiState?.collectSliceWithLifecycle { it.clientIdOverride.orEmpty() }?.value
    val layouts = LocalCockpitLayoutManager.current
    val mode = layouts?.mode?.collectAsStateWithLifecycle()?.value ?: CockpitLayoutMode.PANELS
    val tailnet = LocalTailnetStatus.current?.collectAsStateWithLifecycle()?.value
    val config = account.config
    LaunchedEffect(config) { state.settle(serverAddresses(config)) }
    LaunchedEffect(spotifyOverride) {
        if (spotifyOverride != null) state.settle(mapOf(SettingsField.SPOTIFY_ID to spotifyOverride))
    }
    // Before the content, so that a page on a narrow panel goes back to the list first.
    BackHandler(enabled = closable) { state.leave() }
    SettingsFrame(
        state = state,
        items = listOf(
            SettingsSection.STREAM to streamSummary(stream.config),
            SettingsSection.MEDIA to spotifySummary(spotifyAuth),
            SettingsSection.SERVERS to serversSummary(config),
            SettingsSection.LAYOUT to mode.label,
            SettingsSection.ACCOUNT to accountSummary(account),
            SettingsSection.ABOUT to "Version ${BuildConfig.VERSION_NAME}",
        ).map { (section, value) -> RailItem(section, section.label, value) },
        about = { it.about ?: stream.hostName?.takeIf { _ -> it == SettingsSection.STREAM }?.let { pc -> "For $pc" } },
        problem = problem.takeIf { showProblem },
        onDismissProblem = dashboardViewModel::clearError,
        onClose = if (closable) ({ state.leave() }) else null,
        modifier = modifier,
    ) { section ->
        when (section) {
            SettingsSection.STREAM -> StreamPage(stream, streamViewModel)
            SettingsSection.MEDIA -> MediaPage(spotify, onSetUp = { state.open(SettingsSection.ABOUT) })
            SettingsSection.SERVERS -> ServersPage(state, config, dashboardViewModel::updateAuthentikConfig)
            // The other layout would open with Settings in front, so what is typed is dealt with first.
            SettingsSection.LAYOUT -> LayoutPage(mode) { picked -> state.leave { layouts?.setMode(picked) } }
            SettingsSection.ACCOUNT -> AccountPage(state, account, tailnet, dashboardViewModel)
            SettingsSection.ABOUT -> AboutPage(state, spotify)
        }
    }
}
