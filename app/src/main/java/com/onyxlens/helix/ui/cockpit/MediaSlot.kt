package com.onyxlens.helix.ui.cockpit

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.onyxlens.helix.spotify.SpotifyViewModel
import com.onyxlens.helix.ui.spotify.SpotifyPage
import com.onyxlens.helix.ui.state.TrackRecomposition
import com.onyxlens.helix.ui.theme.HelixTextSecondary

/** Spotify in the Media panel. Follows the music as long as it is on screen. */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
fun MusicSlot(
    spotifyViewModel: SpotifyViewModel?,
    modifier: Modifier = Modifier,
) {
    TrackRecomposition("MusicSlot")
    if (spotifyViewModel == null) {
        Text(
            "Spotify is not available here.",
            style = MaterialTheme.typography.bodyLarge,
            color = HelixTextSecondary,
            modifier = modifier.padding(horizontal = 14.dp),
        )
        return
    }
    // Not while Helix is in the background: the page stays composed there, and would go on asking Spotify.
    LifecycleStartEffect(spotifyViewModel) {
        spotifyViewModel.start()
        onStopOrDispose { spotifyViewModel.stop() }
    }
    SpotifyPage(spotifyViewModel, modifier.padding(horizontal = 14.dp))
}
