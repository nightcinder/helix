package com.onyxlens.helix.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Switch
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onyxlens.helix.spotify.SpotifyAuthState
import com.onyxlens.helix.spotify.SpotifyViewModel
import com.onyxlens.helix.ui.spotify.openBrowser
import com.onyxlens.helix.ui.spotify.openNotificationAccessSettings
import com.onyxlens.helix.ui.theme.RoseError

/** Media page: one card per source with an icon tile, a plain status line and one clear action. */
@Composable
internal fun MediaPage(
    spotifyViewModel: SpotifyViewModel?,
    onOpenAdvanced: () -> Unit,
) {
    if (spotifyViewModel != null) {
        SpotifyCard(spotifyViewModel, onOpenAdvanced)
    } else {
        BodyText("No media services are available in this window.")
    }
}

@Composable
private fun SpotifyCard(viewModel: SpotifyViewModel, onOpenAdvanced: () -> Unit) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val card = spotifyCard(state.auth, state.local)
    SourceCard(
        icon = Icons.Default.MusicNote,
        name = "Spotify",
        card = card,
        actionEnabled = state.auth != SpotifyAuthState.Authorizing,
        onAction = {
            when (card.action) {
                CardAction.SIGN_OUT -> viewModel.signOut()
                CardAction.SIGN_IN -> viewModel.signIn { url -> openBrowser(context, url) }
                CardAction.ALLOW_ACCESS -> openNotificationAccessSettings(context)
                CardAction.SET_UP -> onOpenAdvanced()
                else -> Unit
            }
        },
    ) {
        // Allow access is the primary action while access is missing; sign-in/out stays reachable beside it.
        if (card.action == CardAction.ALLOW_ACCESS) {
            if (state.isSignedIn) {
                TextButton(onClick = viewModel::signOut) { Text("Sign out of Spotify", fontSize = 14.sp) }
            } else {
                TextButton(onClick = { viewModel.signIn { url -> openBrowser(context, url) } }) {
                    Text("Sign in for playlists and devices", fontSize = 14.sp)
                }
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .toggleable(
                    value = state.pauseOnVideoStart,
                    role = Role.Switch,
                    onValueChange = viewModel::setPauseOnVideoStart,
                ),
        ) {
            Text("Pause Spotify when video starts", fontSize = 14.sp, modifier = Modifier.weight(1f))
            Switch(
                checked = state.pauseOnVideoStart,
                onCheckedChange = null,
            )
        }
        (state.auth as? SpotifyAuthState.Failed)?.let { Text(it.message, fontSize = 14.sp, color = RoseError) }
        state.message?.let { msg ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(msg, fontSize = 14.sp, color = RoseError, modifier = Modifier.weight(1f))
                TextButton(onClick = viewModel::dismissMessage) { Text("Dismiss", fontSize = 14.sp) }
            }
        }
    }
}
