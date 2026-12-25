package com.onyxlens.helix.ui.spotify

import androidx.compose.runtime.Immutable
import com.onyxlens.helix.spotify.SpotifyUiState

/** What every song row shows besides the song: hearts, the queue, and which one plays. */
@Immutable
internal data class SongMarks(
    val liked: Set<String>,
    val pendingLikes: Set<String>,
    val queued: Set<String>,
    val pendingQueues: Set<String> = emptySet(),
    val playing: String?,
) {
    constructor(state: SpotifyUiState, playing: String?) :
        this(state.likedTrackUris, state.pendingLikeUris, state.queuedUris, state.pendingQueueUris, playing)
}
