package com.onyxlens.helix.ui.spotify

import com.onyxlens.helix.spotify.SpotifyAuthState
import com.onyxlens.helix.spotify.SpotifyUiState
import com.onyxlens.helix.spotify.resolveNowPlaying

/**
 * What Spotify is doing, in one line of the Media rail. Music on this device can play without a sign-in, so the song
 * goes first. Null is a window that has no Spotify.
 */
internal fun spotifyLine(state: SpotifyUiState?): String {
    val song = state?.let { resolveNowPlaying(it.local, it.nowPlaying, it.likedTrackUris) }?.takeIf { it.title != "" }
    return when {
        state == null -> "Not available here"
        song != null -> if (song.isPlaying) song.title else "Paused: ${song.title}"
        state.isSignedIn -> "Nothing playing"
        state.auth == SpotifyAuthState.NotConfigured -> "Needs a client ID"
        state.auth == SpotifyAuthState.Authorizing -> "Waiting for the browser"
        else -> "Not connected"
    }
}
