package com.onyxlens.helix.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onyxlens.helix.ui.state.DashboardViewModel

/**
 * Settings inside a panel. Closing them shows again what they covered; where they are a tab of their own [closable] is
 * false, because the tab has the way out.
 */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
fun SettingsPanel(
    dashboardViewModel: DashboardViewModel,
    state: SettingsState,
    modifier: Modifier = Modifier,
    closable: Boolean = true,
) {
    val dashboard by dashboardViewModel.uiState.collectAsStateWithLifecycle()
    // Before the content, so that a page on a narrow panel goes back to the list first.
    BackHandler(enabled = closable) { state.leave() }
    SettingsScreen(
        state = state,
        sessionState = dashboard.authState,
        isLoading = dashboard.isLoading,
        errorMessage = dashboard.errorMessage,
        onSilentRefresh = dashboardViewModel::silentRefresh,
        onSignOut = dashboardViewModel::signOut,
        onUpdateConfig = dashboardViewModel::updateAuthentikConfig,
        onClose = if (closable) ({ state.leave() }) else null,
        modifier = modifier,
    )
}
