@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.spotify

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.spotify.LocalPlayerState
import com.onyxlens.helix.spotify.SpotifyDisplayNowPlaying
import com.onyxlens.helix.spotify.SpotifyTab
import com.onyxlens.helix.spotify.SpotifyTrack
import com.onyxlens.helix.spotify.SpotifyUiState
import com.onyxlens.helix.spotify.SpotifyViewModel
import com.onyxlens.helix.spotify.resolveNowPlaying
import com.onyxlens.helix.spotify.spotifyWaitLine
import com.onyxlens.helix.ui.parts.HelixTabs
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import com.onyxlens.helix.ui.theme.HelixError
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.workspace.RowButton
import com.onyxlens.helix.ui.workspace.RowIcon
import com.onyxlens.helix.ui.workspace.tile
import kotlinx.coroutines.delay

/** Under this height the song takes two rows instead of three, so that the lists keep some room. */
private val RoomyHeight = 520.dp

/** Under this height the song scrolls away, so that the lists can have the whole page. */
private val LowHeight = 360.dp

/** From this width the time bar still has a useful length next to the three buttons. */
private val WideSong = 400.dp

/** The height of the compact song with the gap under it, with the time next to the buttons and under them. */
private val WideSongRoom = 136.dp
private val NarrowSongRoom = 184.dp

/** What plays, without the time, or why nothing can play here. */
private data class SpotifyPlayer(val song: SpotifyDisplayNowPlaying?, val local: LocalPlayerState?)

/**
 * Spotify: what plays on top, then the library, the liked songs, search and the queue. Music on this device can be
 * controlled without a sign-in, so the song is there in every state.
 */
@Composable
internal fun SpotifyPage(viewModel: SpotifyViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.uiState.collectSliceWithLifecycle { it.withoutPlaybackState() }
    val player by viewModel.uiState.collectSliceWithLifecycle {
        val song = resolveNowPlaying(it.local, it.nowPlaying, it.likedTrackUris)?.copy(positionMs = 0L)
        // With a song on screen, the state behind it changes every second and is not shown.
        SpotifyPlayer(song, it.local.takeIf { song == null })
    }
    SpotifyPage(state, player.song, player.local, viewModel, modifier)
}

/** [local] says why there is no [song]. */
@Composable
internal fun SpotifyPage(
    state: SpotifyUiState,
    song: SpotifyDisplayNowPlaying?,
    local: LocalPlayerState?,
    viewModel: SpotifyViewModel,
    modifier: Modifier = Modifier,
) {
    val scroll = rememberScrollState()
    val songFirst = remember(scroll) { ScrollsFirst(scroll) }
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val compact = maxHeight < RoomyHeight
        val wide = maxWidth >= WideSong
        // Always the same layout, only higher: a keyboard that opens must not build the page again.
        val more = when {
            maxHeight >= LowHeight || !state.isSignedIn -> 0.dp
            wide -> WideSongRoom
            else -> NarrowSongRoom
        }
        Column(
            modifier = Modifier.verticalScroll(scroll).height(maxHeight + more),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            state.message?.let { Notice(it, state, viewModel) }
            if (song != null) {
                val likes = SpotifyLikes(state.pendingLikeUris, viewModel::toggleLike).takeIf { state.isSignedIn }
                NowPlayingCard(song, viewModel, likes, compact, wide)
            } else if (state.isSignedIn) {
                NothingPlaying(local)
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth().nestedScroll(songFirst)) {
                if (state.isSignedIn) {
                    Lists(state, SongMarks(state, playing = song?.trackUri), viewModel)
                } else {
                    NotSignedIn(state, local, viewModel)
                }
            }
        }
    }
}

@Composable
private fun Lists(state: SpotifyUiState, marks: SongMarks, viewModel: SpotifyViewModel) {
    val tabs = SpotifyTab.entries
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HelixTabs(
            labels = tabs.map(::tabLabel),
            selectedIndex = tabs.indexOf(state.selectedTab),
            onSelect = { viewModel.selectTab(tabs[it]) },
        )
        when (state.selectedTab) {
            SpotifyTab.LIBRARY -> LibraryTab(state, marks, viewModel)
            SpotifyTab.LIKES -> LikedTab(state, marks, viewModel)
            SpotifyTab.SEARCH -> SearchTab(state, marks, viewModel)
            SpotifyTab.QUEUE -> QueueTab(state, marks, viewModel)
        }
    }
}

private fun tabLabel(tab: SpotifyTab): String = when (tab) {
    SpotifyTab.LIBRARY -> "Library"
    SpotifyTab.LIKES -> "Liked"
    SpotifyTab.SEARCH -> "Search"
    SpotifyTab.QUEUE -> "Queue"
}

/** Lets [page] scroll up to its end before the list in it does. On the way back the list goes first by itself. */
private class ScrollsFirst(private val page: ScrollState) : NestedScrollConnection {
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
        if (available.y < 0f) Offset(0f, -page.dispatchRawDelta(-available.y)) else Offset.Zero
}

/** What went wrong, with one Retry. While Spotify wants no calls, the line counts down and Retry waits. */
@Composable
private fun Notice(message: String, state: SpotifyUiState, viewModel: SpotifyViewModel) {
    val left = if (state.mustWait) waitLeft(viewModel) else null
    Row(
        modifier = Modifier.fillMaxWidth().tile().padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            left?.let(::spotifyWaitLine) ?: message,
            style = MaterialTheme.typography.bodyMedium,
            color = HelixError,
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 8.dp)
                .semantics {
                    liveRegion = LiveRegionMode.Polite
                    // Read out once, not with each second.
                    if (left != null) contentDescription = message
                },
        )
        if (state.canRetry) {
            RowButton("Retry", of = null, enabled = left == null || left == 0L, onClick = viewModel::retry)
        }
        RowIcon(HelixIcons.Close, "Dismiss", onClick = viewModel::dismissMessage)
    }
}

@Composable
private fun waitLeft(viewModel: SpotifyViewModel): Long {
    var left by remember { mutableLongStateOf(viewModel.waitLeftSeconds()) }
    LaunchedEffect(viewModel) {
        while (true) {
            delay(COUNT_MS)
            left = viewModel.waitLeftSeconds()
        }
    }
    return left
}

private const val COUNT_MS = 1_000L

/** What a heart does, and which hearts wait for an answer. */
internal class SpotifyLikes(
    val pending: Set<String>,
    val onToggle: (SpotifyTrack) -> Unit,
)
