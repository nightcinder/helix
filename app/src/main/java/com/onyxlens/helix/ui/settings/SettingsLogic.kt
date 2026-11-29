package com.onyxlens.helix.ui.settings

import com.onyxlens.helix.spotify.LocalPlayerState
import com.onyxlens.helix.spotify.SpotifyAuthState

/** Pure text and action rules for the Settings media cards (unit tested). One plain status line per source. */

enum class SettingsSection(val label: String) {
    MEDIA("Media"),
    STREAM("Stream"),
    TERMINAL("Terminal"),
    SERVERS("Servers"),
    ACCOUNT("Account"),
    ABOUT("About"),
}

/** The single action a media card offers. */
enum class CardAction(val label: String) {
    SIGN_IN("Sign in"),
    SIGN_OUT("Sign out"),
    ALLOW_ACCESS("Allow access"),
    SET_UP("Set up"),
    CANCEL("Cancel"),
}

data class CardState(val status: String, val action: CardAction)

fun spotifyCard(auth: SpotifyAuthState, local: LocalPlayerState): CardState = when {
    auth == SpotifyAuthState.NotConfigured -> CardState("Not set up · add a client id under About", CardAction.SET_UP)
    local == LocalPlayerState.NeedsNotificationAccess -> CardState("Needs notification access…", CardAction.ALLOW_ACCESS)
    auth == SpotifyAuthState.SignedIn -> CardState("Connected · signed in", CardAction.SIGN_OUT)
    auth == SpotifyAuthState.Authorizing -> CardState("Waiting for the browser…", CardAction.SIGN_IN)
    else -> CardState("Not signed in", CardAction.SIGN_IN)
}
