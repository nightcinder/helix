package com.onyxlens.helix.ui.cockpit

import com.onyxlens.helix.spotify.LocalPlayerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaChooserTest {
    @Test
    fun plezyAndYoutubeProvideOwnVideoSurface() {
        assertFalse(mediaChoiceProvidesOwnSurface(null))
        assertFalse(mediaChoiceProvidesOwnSurface(MediaChoice.SPOTIFY))
        assertTrue(mediaChoiceProvidesOwnSurface(MediaChoice.PLEZY))
        assertTrue(mediaChoiceProvidesOwnSurface(MediaChoice.YOUTUBE))
    }

    @Test
    fun spotifySlotOpensStraightIntoContent() {
        assertEquals(SpotifySlotState.NOT_CONFIGURED, spotifySlotState(isConfigured = false, isSignedIn = false))
        assertEquals(SpotifySlotState.SIGNED_OUT, spotifySlotState(isConfigured = true, isSignedIn = false))
        assertEquals(SpotifySlotState.SIGNED_IN, spotifySlotState(isConfigured = true, isSignedIn = true))
    }

    @Test
    fun notificationHintOnlyWhenAccessMissing() {
        assertTrue(needsNotificationAccessHint(LocalPlayerState.NeedsNotificationAccess))
        assertFalse(needsNotificationAccessHint(LocalPlayerState.LocalPlayerUnavailable(installed = true)))
        assertFalse(needsNotificationAccessHint(null))
    }

    @Test
    fun youtubeIsAChoice() {
        assertTrue(MediaChoice.YOUTUBE in MediaChoice.entries)
    }
}
