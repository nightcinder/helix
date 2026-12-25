@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import com.onyxlens.helix.BuildConfig
import com.onyxlens.helix.core.model.SiteConfig
import com.onyxlens.helix.spotify.SpotifyClientConfig
import com.onyxlens.helix.spotify.SpotifyViewModel
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import com.onyxlens.helix.ui.theme.HelixTextSecondary

/** What the build got from its own settings. Only whether, because an address is nobody else's business. */
private val BUILT_IN = listOf(
    "Termix" to SiteConfig.TERMIX_URL,
    "Authentik" to SiteConfig.AUTHENTIK_URL,
    "Prometheus" to SiteConfig.PROMETHEUS_URL,
    "Grafana" to SiteConfig.GRAFANA_URL,
    "Jellyfin" to SiteConfig.JELLYFIN_URL,
)

@Composable
internal fun AboutPage(state: SettingsState, spotify: SpotifyViewModel?) {
    FactRow("Version", BuildConfig.VERSION_NAME)
    if (spotify != null) SpotifyIdField(state, spotify)
    GroupTitle("Built into this copy")
    BUILT_IN.forEach { (name, value) ->
        if (value.isBlank()) FactRow(name, "Not set", HelixTextSecondary) else FactRow(name, "Set")
    }
}

/** The public ID of a Spotify app. An empty one brings back what is built in. */
@Composable
private fun SpotifyIdField(state: SettingsState, viewModel: SpotifyViewModel) {
    val field = SettingsField.SPOTIFY_ID
    val override by viewModel.uiState.collectSliceWithLifecycle { it.clientIdOverride }
    val configured by viewModel.uiState.collectSliceWithLifecycle { it.isConfigured }
    val saved = override.orEmpty()
    var refused by remember { mutableStateOf(false) }
    var sent by remember { mutableStateOf(false) }
    val typed = state.draft(field)
    FieldTile(
        label = field.label,
        value = typed ?: saved,
        onChange = {
            refused = false
            sent = false
            state.type(field, it, saved)
        },
        problem = "This is not a Spotify client ID.".takeIf { refused },
        empty = if (configured) "Built in" else "Not set",
        keyboard = KeyboardType.Ascii,
    )
    SaveRow(unsaved = typed != null, saved = sent) {
        val id = typed.orEmpty().trim()
        refused = id.isNotEmpty() && !SpotifyClientConfig.isClientId(id)
        sent = !refused
        if (sent) viewModel.setClientIdOverride(id)
    }
}
