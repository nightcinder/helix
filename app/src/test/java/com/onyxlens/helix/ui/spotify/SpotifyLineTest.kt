package com.onyxlens.helix.ui.spotify

import com.onyxlens.helix.spotify.SpotifyAuthState
import com.onyxlens.helix.spotify.SpotifyNowPlaying
import com.onyxlens.helix.spotify.SpotifyTrack
import com.onyxlens.helix.spotify.SpotifyUiState
import org.junit.Assert.assertEquals
import org.junit.Test

class SpotifyLineTest {
    private val song = SpotifyTrack("1", "Morning", "Artist", "spotify:track:1")
    private fun playing(isPlaying: Boolean) = SpotifyNowPlaying(song, isPlaying, 1_000, 180_000)

    @Test
    fun everyLineCase() {
        assertEquals("Not available here", spotifyLine(null))
        assertEquals("Morning", spotifyLine(SpotifyUiState(
            auth = SpotifyAuthState.SignedIn,
            nowPlaying = playing(isPlaying = true),
        )))
        assertEquals("Paused: Morning", spotifyLine(SpotifyUiState(
            auth = SpotifyAuthState.SignedIn,
            nowPlaying = playing(isPlaying = false),
        )))
        assertEquals("Nothing playing", spotifyLine(SpotifyUiState(auth = SpotifyAuthState.SignedIn)))
        assertEquals("Needs a client ID", spotifyLine(SpotifyUiState(auth = SpotifyAuthState.NotConfigured)))
        assertEquals("Waiting for the browser", spotifyLine(SpotifyUiState(auth = SpotifyAuthState.Authorizing)))
        assertEquals("Not connected", spotifyLine(SpotifyUiState(auth = SpotifyAuthState.SignedOut)))
    }
}
