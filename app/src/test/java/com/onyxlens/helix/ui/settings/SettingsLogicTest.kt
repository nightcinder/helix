package com.onyxlens.helix.ui.settings

import com.onyxlens.helix.spotify.LocalPlayerState
import com.onyxlens.helix.spotify.SpotifyAuthState
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsLogicTest {
    @Test
    fun spotifyStatusLines() {
        val needs = LocalPlayerState.NeedsNotificationAccess
        assertEquals(CardAction.SET_UP, spotifyCard(SpotifyAuthState.NotConfigured, needs).action)
        assertEquals(CardState("Needs notification access…", CardAction.ALLOW_ACCESS), spotifyCard(SpotifyAuthState.SignedOut, needs))
        val unavailable = LocalPlayerState.LocalPlayerUnavailable(installed = true)
        assertEquals(CardState("Not signed in", CardAction.SIGN_IN), spotifyCard(SpotifyAuthState.SignedOut, unavailable))
        assertEquals(CardState("Connected · signed in", CardAction.SIGN_OUT), spotifyCard(SpotifyAuthState.SignedIn, unavailable))
    }
}
