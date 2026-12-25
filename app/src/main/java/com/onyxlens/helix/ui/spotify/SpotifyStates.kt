@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.spotify

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.spotify.LocalPlayerState
import com.onyxlens.helix.spotify.SpotifyAuthState
import com.onyxlens.helix.spotify.SpotifyUiState
import com.onyxlens.helix.spotify.SpotifyViewModel
import com.onyxlens.helix.ui.theme.CornerMedium
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonVariant
import com.onyxlens.helix.ui.theme.HelixError
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary

/** In the place of the song: why there is none, and what to do about it. */
@Composable
internal fun NothingPlaying(local: LocalPlayerState?) {
    val context = LocalContext.current
    when {
        local is LocalPlayerState.NeedsNotificationAccess -> NotificationAccess(HelixButtonVariant.Primary)
        local is LocalPlayerState.LocalPlayerUnavailable && !local.installed ->
            SpotifyState("The Spotify app is not on this device.") {
                HelixButton("Get Spotify", onClick = { openSpotifyInStore(context) })
            }
        else -> SpotifyState("Nothing playing") {
            HelixButton("Open Spotify", variant = HelixButtonVariant.Secondary, onClick = { openSpotifyApp(context) })
        }
    }
}

@Composable
private fun NotificationAccess(variant: HelixButtonVariant) {
    val context = LocalContext.current
    SpotifyState("Helix needs notification access to control Spotify.") {
        HelixButton("Allow access", variant = variant, onClick = { openNotificationAccessSettings(context) })
    }
}

/**
 * No client ID or no sign-in. Notification access is asked for here too: with it, the music on this device can be
 * controlled without a sign-in.
 */
@Composable
internal fun NotSignedIn(state: SpotifyUiState, local: LocalPlayerState?, viewModel: SpotifyViewModel) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(32.dp, Alignment.CenterVertically),
    ) {
        if (state.isConfigured) Connect(state.auth, viewModel) else ClientId(viewModel)
        if (local is LocalPlayerState.NeedsNotificationAccess) NotificationAccess(HelixButtonVariant.Secondary)
    }
}

@Composable
private fun Connect(auth: SpotifyAuthState, viewModel: SpotifyViewModel) {
    val context = LocalContext.current
    val waiting = auth == SpotifyAuthState.Authorizing
    SpotifyState(
        title = if (waiting) "Finish signing in to Spotify in the browser." else "Connect Spotify to see your library.",
        problem = (auth as? SpotifyAuthState.Failed)?.message,
    ) {
        // The browser can be closed without an answer, so there is always a way to start again.
        HelixButton(
            label = if (waiting) "Open the browser again" else "Connect Spotify",
            onClick = { viewModel.signIn { url -> openBrowser(context, url) } },
        )
    }
}

@Composable
private fun ClientId(viewModel: SpotifyViewModel) {
    var input by rememberSaveable { mutableStateOf("") }
    val save: () -> Unit = { if (input.isNotBlank()) viewModel.setClientIdOverride(input) }
    SpotifyState(
        title = "Spotify needs a client ID first.",
        detail = "It is the public ID of your own app in the Spotify developer dashboard. Helix needs no secret.",
    ) {
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            label = { Text("Client ID") },
            singleLine = true,
            shape = RoundedCornerShape(CornerMedium),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { save() }),
            modifier = Modifier.fillMaxWidth(),
        )
        HelixButton("Save", enabled = input.isNotBlank(), onClick = save)
    }
}

@Composable
private fun SpotifyState(
    title: String,
    detail: String? = null,
    problem: String? = null,
    action: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Normal, color = HelixText)
        if (detail != null) {
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = HelixTextSecondary)
        }
        if (problem != null) Text(problem, style = MaterialTheme.typography.bodyMedium, color = HelixError)
        action()
    }
}
