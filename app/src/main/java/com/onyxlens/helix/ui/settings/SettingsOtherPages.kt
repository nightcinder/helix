package com.onyxlens.helix.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onyxlens.helix.BuildConfig
import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.core.model.AuthentikConfig
import com.onyxlens.helix.core.model.SiteConfig
import com.onyxlens.helix.spotify.SpotifyViewModel
import com.onyxlens.helix.ui.auth.CockpitLayoutCard
import com.onyxlens.helix.ui.auth.DekStatusRow
import com.onyxlens.helix.ui.auth.HostStatusRow
import com.onyxlens.helix.ui.auth.LocalBiometricLockManager
import com.onyxlens.helix.ui.auth.SessionLockCard
import com.onyxlens.helix.ui.layout.CockpitLayoutMode
import com.onyxlens.helix.ui.layout.LocalCockpitLayoutManager
import com.onyxlens.helix.ui.theme.CyanPrimary
import com.onyxlens.helix.ui.theme.OnCyanPrimary
import com.onyxlens.helix.ui.theme.CornerLarge

@Composable
private fun SaveButton(onClick: () -> Unit, enabled: Boolean) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(CornerLarge),
        colors = ButtonDefaults.buttonColors(containerColor = CyanPrimary, contentColor = OnCyanPrimary),
        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
    ) { Text("Save", fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
}

@Composable
internal fun StreamPage(sessionState: AuthSessionState, onUpdateConfig: (AuthentikConfig) -> Unit) {
    val config = sessionState.config
    var moonlight by remember(config.moonlightBaseUrl) { mutableStateOf(config.moonlightBaseUrl) }
    SettingsCard {
        CardTitle("Moonlight")
        BodyText("The address of your Moonlight / Sunshine web service.")
        UrlField("Moonlight URL", moonlight, { moonlight = it })
        SaveButton(
            onClick = { onUpdateConfig(config.copy(moonlightBaseUrl = moonlight.trim())) },
            enabled = moonlight.trim() != config.moonlightBaseUrl,
        )
    }
    val envLayoutManager = LocalCockpitLayoutManager.current
    val layoutMode = envLayoutManager?.mode?.collectAsStateWithLifecycle()?.value ?: CockpitLayoutMode.PANELS
    CockpitLayoutCard(selectedMode = layoutMode, onSelectMode = { envLayoutManager?.setMode(it) })
}

@Composable
internal fun TerminalPage(sessionState: AuthSessionState, onUpdateConfig: (AuthentikConfig) -> Unit) {
    val config = sessionState.config
    var termix by remember(config.termixBaseUrl) { mutableStateOf(config.termixBaseUrl) }
    SettingsCard {
        CardTitle("Termix")
        BodyText("Terminal sessions, Docker consoles and the host list come from your Termix server.")
        UrlField("Termix URL", termix, { termix = it })
        SaveButton(
            onClick = { onUpdateConfig(config.copy(termixBaseUrl = termix.trim())) },
            enabled = termix.trim() != config.termixBaseUrl,
        )
    }
}

@Composable
internal fun ServersPage(sessionState: AuthSessionState, onUpdateConfig: (AuthentikConfig) -> Unit) {
    val config = sessionState.config
    var authentik by remember(config.authentikBaseUrl) { mutableStateOf(config.authentikBaseUrl) }
    var prometheus by remember(config.prometheusBaseUrl) { mutableStateOf(config.prometheusBaseUrl) }
    var grafana by remember(config.grafanaBaseUrl) { mutableStateOf(config.grafanaBaseUrl) }
    SettingsCard {
        CardTitle("Server addresses")
        BodyText("Sign-in and monitoring services. Prometheus and Grafana are optional.")
        UrlField("Authentik URL", authentik, { authentik = it })
        UrlField("Prometheus URL (optional)", prometheus, { prometheus = it })
        UrlField("Grafana URL (optional)", grafana, { grafana = it })
        SaveButton(
            onClick = {
                onUpdateConfig(
                    config.copy(
                        authentikBaseUrl = authentik.trim(),
                        prometheusBaseUrl = prometheus.trim(),
                        grafanaBaseUrl = grafana.trim(),
                    ),
                )
            },
            enabled = authentik.trim() != config.authentikBaseUrl ||
                prometheus.trim() != config.prometheusBaseUrl ||
                grafana.trim() != config.grafanaBaseUrl,
        )
    }
}

@Composable
internal fun AccountPage(sessionState: AuthSessionState, onSignOut: () -> Unit) {
    SettingsCard {
        CardTitle("Helix account")
        BodyText(
            if (sessionState.isAuthenticated) "Signed in as ${sessionState.username ?: "your Helix account"}."
            else "Not signed in.",
        )
        if (sessionState.isAuthenticated) {
            Button(
                onClick = onSignOut,
                shape = RoundedCornerShape(CornerLarge),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) { Text("Sign out of Helix", fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
        }
    }
    val envLockManager = LocalBiometricLockManager.current
    val lockState = envLockManager?.state?.collectAsStateWithLifecycle()?.value
    if (sessionState.isAuthenticated && lockState != null) {
        SessionLockCard(
            state = lockState,
            onToggleEnabled = { envLockManager.setEnabled(it) },
            onSelectTimeout = { envLockManager.setTimeoutMinutes(it) },
            onLockNow = { envLockManager.lockNow(true) },
        )
    }
}

@Composable
internal fun AboutPage(
    sessionState: AuthSessionState,
    spotifyViewModel: SpotifyViewModel?,
    isLoading: Boolean,
    onSilentRefresh: () -> Unit,
    /** Owned by the screen so Spotify "Set up" can open About with Advanced already expanded. */
    advancedOpen: Boolean,
    onAdvancedOpenChange: (Boolean) -> Unit,
) {
    SettingsCard {
        CardTitle("Project Helix")
        BodyText("Version ${BuildConfig.VERSION_NAME}")
    }
    SettingsCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            CardTitle("Advanced")
            TextButton(onClick = { onAdvancedOpenChange(!advancedOpen) }) { Text(if (advancedOpen) "Hide" else "Show", fontSize = 14.sp) }
        }
        if (advancedOpen) {
            Text("Session diagnostics", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
            HostStatusRow(hostStatus = sessionState.authentikStatus)
            HostStatusRow(hostStatus = sessionState.termixStatus)
            HostStatusRow(hostStatus = sessionState.moonlightStatus)
            DekStatusRow(
                isUnlocked = sessionState.isDekUnlocked,
                dataStatusDetail = sessionState.dataStatus?.code ?: sessionState.dataStatus?.status,
            )
            OutlinedButton(
                onClick = onSilentRefresh,
                enabled = !isLoading,
                shape = RoundedCornerShape(CornerLarge),
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) { Text("Refresh session", fontSize = 14.sp) }

            Text("Build-time site values", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
            val values = listOf(
                "Authentik" to SiteConfig.AUTHENTIK_URL,
                "Termix" to SiteConfig.TERMIX_URL,
                "Moonlight" to SiteConfig.MOONLIGHT_URL,
                "Prometheus" to SiteConfig.PROMETHEUS_URL,
                "Grafana" to SiteConfig.GRAFANA_URL,
                "Jellyfin" to SiteConfig.JELLYFIN_URL,
            )
            Text(
                values.joinToString("\n") { (name, value) -> "$name: ${value.ifBlank { "(not set)" }}" },
                fontSize = 14.sp,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (spotifyViewModel != null) SpotifyClientIdField(spotifyViewModel)
        }
    }
}

@Composable
private fun SpotifyClientIdField(viewModel: SpotifyViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var input by remember(state.clientIdOverride) { mutableStateOf(state.clientIdOverride.orEmpty()) }
    Text("Spotify client id", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
    BodyText("Set HELIX_SPOTIFY_CLIENT_ID at build time, or enter your Spotify app's public client id here (no secret needed).")
    UrlField("Spotify client id", input, { input = it })
    SaveButton(onClick = { viewModel.setClientIdOverride(input) }, enabled = input.trim() != state.clientIdOverride.orEmpty())
}
