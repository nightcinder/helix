package com.onyxlens.helix.ui.cockpit

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onyxlens.helix.spotify.LocalPlayerState
import com.onyxlens.helix.spotify.SpotifyAuthState
import com.onyxlens.helix.spotify.SpotifyUiState
import com.onyxlens.helix.spotify.SpotifyViewModel
import com.onyxlens.helix.ui.state.TrackRecomposition
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import kotlinx.coroutines.flow.StateFlow
import com.onyxlens.helix.ui.spotify.NotConfiguredCard
import com.onyxlens.helix.ui.spotify.SpotifyBrowse
import com.onyxlens.helix.ui.spotify.openBrowser
import com.onyxlens.helix.ui.spotify.openNotificationAccessSettings
import com.onyxlens.helix.ui.theme.CyanPrimary

/** What the Spotify slot shows. Pure so it can be unit tested. */
enum class SpotifySlotState { NOT_CONFIGURED, SIGNED_OUT, SIGNED_IN }

fun spotifySlotState(isConfigured: Boolean, isSignedIn: Boolean): SpotifySlotState = when {
    !isConfigured -> SpotifySlotState.NOT_CONFIGURED
    isSignedIn -> SpotifySlotState.SIGNED_IN
    else -> SpotifySlotState.SIGNED_OUT
}

/** The notification-access hint is the only Settings link left in the slot. */
fun needsNotificationAccessHint(local: LocalPlayerState?): Boolean = local is LocalPlayerState.NeedsNotificationAccess

/**
 * The Spotify source of the Media chooser: now-playing row on top (only while a local session is active), then
 * either the Devices / Playlists / Liked Songs tabs (signed in) or a single Connect Spotify state.
 */
@Composable
fun MusicSlot(
    spotifyViewModel: SpotifyViewModel?,
    modifier: Modifier = Modifier,
) {
    TrackRecomposition("MusicSlot")
    val context = LocalContext.current
    if (spotifyViewModel != null) {
        DisposableEffect(spotifyViewModel) {
            spotifyViewModel.start()
            onDispose { spotifyViewModel.stop() }
        }
    }
    val slotShell = spotifyViewModel?.uiState?.collectSliceWithLifecycle {
        it.withoutPlaybackState() to needsNotificationAccessHint(it.local)
    }?.value
    val spotify = slotShell?.first
    val needsNotificationHint = slotShell?.second == true

    Column(
        modifier = modifier.fillMaxSize().padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SectionLabel("Spotify")
        if (spotifyViewModel == null || spotify == null) {
            Text("Spotify is not available here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }
        MusicLocalPlaybackCard(spotifyViewModel = spotifyViewModel)
        if (needsNotificationHint) {
            Text(
                "Allow notification access to control Spotify on this device",
                color = CyanPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .defaultMinSize(minHeight = DockTouchTarget)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { openNotificationAccessSettings(context) }
                    .padding(horizontal = 2.dp)
                    .wrapContentHeight(Alignment.CenterVertically),
            )
        }

        when (spotifySlotState(spotify.isConfigured, spotify.isSignedIn)) {
            SpotifySlotState.SIGNED_IN -> Column(modifier = Modifier.weight(1f)) {
                SpotifyBrowse(viewModel = spotifyViewModel)
            }
            SpotifySlotState.NOT_CONFIGURED -> Column(modifier = Modifier.weight(1f)) {
                NotConfiguredCard(spotify, spotifyViewModel::setClientIdOverride)
            }
            SpotifySlotState.SIGNED_OUT -> Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Spotify is not connected.", fontWeight = FontWeight.Bold)
                Button(onClick = { spotifyViewModel.signIn { url -> openBrowser(context, url) } }) {
                    Text(if (spotify.auth == SpotifyAuthState.Authorizing) "Waiting for browser..." else "Connect Spotify")
                }
                (spotify.auth as? SpotifyAuthState.Failed)?.let {
                    Text(it.message, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                }
            }
        }
    }
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun MusicLocalPlaybackCard(spotifyViewModel: SpotifyViewModel) {
    TrackRecomposition("MusicLocalPlaybackCard")
    val activeHeader by spotifyViewModel.uiState.collectSliceWithLifecycle { ui ->
        val snap = (ui.local as? LocalPlayerState.Active)?.snapshot
        snap?.copy(positionMs = 0L, durationMs = 0L)
    }
    val s = activeHeader ?: return
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        val art = s.artwork
        if (art != null) {
            Image(
                bitmap = art.asImageBitmap(),
                contentDescription = "Album artwork",
                modifier = Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            if (s.title.isBlank()) {
                Text("Nothing playing", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            } else {
                Text(s.title, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(s.artist, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        IconButton(onClick = { spotifyViewModel.togglePlayPause() }, modifier = Modifier.size(DockTouchTarget)) {
            Icon(
                if (s.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = if (s.isPlaying) "Pause" else "Play",
            )
        }
    }
    MusicLocalProgressLeaf(uiStateFlow = spotifyViewModel.uiState)
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun MusicLocalProgressLeaf(uiStateFlow: StateFlow<SpotifyUiState>) {
    TrackRecomposition("MusicLocalProgressLeaf")
    val progress by uiStateFlow.collectSliceWithLifecycle { ui ->
        val s = (ui.local as? LocalPlayerState.Active)?.snapshot
        if (s != null && s.durationMs > 0) (s.positionMs.toFloat() / s.durationMs).coerceIn(0f, 1f) else 0f
    }
    LinearProgressIndicator(
        progress = { progress },
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        color = CyanPrimary,
        trackColor = MaterialTheme.colorScheme.surfaceVariant,
    )
}
