@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import com.onyxlens.helix.spotify.LocalPlayerState
import com.onyxlens.helix.spotify.SpotifyAuthState
import com.onyxlens.helix.spotify.SpotifyViewModel
import com.onyxlens.helix.ui.spotify.openBrowser
import com.onyxlens.helix.ui.spotify.openNotificationAccessSettings
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonVariant
import com.onyxlens.helix.ui.theme.HelixError
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import com.onyxlens.helix.ui.theme.HelixWarning

@Composable
internal fun MediaPage(spotify: SpotifyViewModel?, onSetUp: () -> Unit) {
    if (spotify == null) {
        SettingsNote("Media belongs to the main window of Helix.")
        return
    }
    // Notification access is given outside Helix, and only a player that is being watched notices it.
    // Not while Helix is in the background: the page stays composed then.
    LifecycleStartEffect(spotify) {
        spotify.start()
        onStopOrDispose { spotify.stop() }
    }
    val ui by spotify.uiState.collectSliceWithLifecycle { it.withoutPlaybackState() }
    val allowed by spotify.uiState.collectSliceWithLifecycle { it.local != LocalPlayerState.NeedsNotificationAccess }
    val context = LocalContext.current
    val account = spotifyAccount(ui.auth)
    SettingsTile(
        title = "Spotify",
        note = account.status,
        noteColor = if (account.failed) HelixError else HelixTextSecondary,
    ) {
        HelixButton(
            label = account.action.label,
            onClick = {
                when (account.action) {
                    SpotifyAction.SIGN_OUT -> spotify.signOut()
                    SpotifyAction.CONNECT -> spotify.signIn { url -> openBrowser(context, url) }
                    SpotifyAction.SET_UP -> onSetUp()
                }
            },
            variant = HelixButtonVariant.Secondary,
        )
    }
    val authError = (ui.auth as? SpotifyAuthState.Failed)?.message
    ui.message?.takeUnless { it == authError }?.let { message ->
        SettingsTile(title = "Spotify did not do that", note = message, noteColor = HelixError) {
            HelixButton("Dismiss", spotify::dismissMessage, variant = HelixButtonVariant.Tertiary)
        }
    }
    SettingsTile(
        title = "Notification access",
        note = if (allowed) "Allowed, so Helix can control playback" else "Needed to control playback on this device",
        noteColor = if (allowed) HelixTextSecondary else HelixWarning,
    ) {
        HelixButton(
            label = if (allowed) "Change" else "Allow",
            onClick = { openNotificationAccessSettings(context) },
            variant = HelixButtonVariant.Secondary,
        )
    }
    SwitchTile(
        title = "Pause Spotify for video",
        note = if (ui.pauseOnVideoStart) "Pauses Spotify when a video starts" else "Off",
        checked = ui.pauseOnVideoStart,
        onChange = spotify::setPauseOnVideoStart,
    )
    FactRow("YouTube", OWN_SIGN_IN)
    FactRow("Plezy", OWN_SIGN_IN)
}

private const val OWN_SIGN_IN = "Signs in on its own page"
