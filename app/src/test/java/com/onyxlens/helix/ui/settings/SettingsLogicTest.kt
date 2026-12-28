package com.onyxlens.helix.ui.settings

import com.onyxlens.helix.core.model.AuthentikConfig
import com.onyxlens.helix.spotify.SpotifyAuthState
import com.onyxlens.helix.tailnet.HomeRelayFailure
import com.onyxlens.helix.tailnet.TailnetStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class SettingsLogicTest {

    @Test
    fun anAddress_isCheckedBeforeItIsSaved() {
        for (good in listOf("https://termix.example.com", " HTTPS://192.0.2.4:8443/ ")) {
            assertNull(good, addressProblem(SettingsField.TERMIX, good))
        }
        // The Termix sign-in never goes over cleartext, not on the LAN either. Other services may still use it.
        for (cleartext in listOf("http://192.0.2.4:8080/", "http://localhost:8080")) {
            assertEquals("Start with https://", addressProblem(SettingsField.TERMIX, cleartext))
            assertNull(cleartext, addressProblem(SettingsField.PROMETHEUS, cleartext))
        }
        for (bad in listOf("termix.example.com", "ftp://termix.example.com", "https://", "https://a b")) {
            assertNotNull(bad, addressProblem(SettingsField.TERMIX, bad))
        }
        // The library takes a space in the path and sends %20.
        for (spaced in listOf("https://a b", "https://a.example.com/x y", "https://a.example.com/\tx", "a b")) {
            assertEquals(spaced, "An address has no spaces.", addressProblem(SettingsField.GRAFANA, spaced))
        }
        assertNotNull("Helix does not work without it", addressProblem(SettingsField.AUTHENTIK, "  "))
        assertNull("optional", addressProblem(SettingsField.GRAFANA, "  "))
    }

    @Test
    fun theSettingsPageShowsItsOwnProblemOnlyWhenNoBannerIsOnScreen() {
        assertTrue(settingsShowsProblemInline(bannerOnScreen = false))
        assertFalse(settingsShowsProblemInline(bannerOnScreen = true))
    }

    @Test
    fun whatWasNotTyped_staysAsItWas() {
        val before = AuthentikConfig(termixBaseUrl = "https://a.example.com", grafanaBaseUrl = "https://g.example.com")
        val after = before.withAddresses(
            mapOf(SettingsField.TERMIX to " https://b.example.com ", SettingsField.GRAFANA to ""),
        )
        assertEquals(before.copy(termixBaseUrl = "https://b.example.com", grafanaBaseUrl = ""), after)
    }

    @Test
    fun theList_saysWhatIsSet() {
        val none = AuthentikConfig(
            authentikBaseUrl = "",
            termixBaseUrl = "",
            prometheusBaseUrl = "",
            grafanaBaseUrl = "",
        )
        assertEquals("None set", serversSummary(none))
        assertEquals("1 set", serversSummary(none.copy(termixBaseUrl = "https://termix.example.com")))
        assertEquals("Spotify connected", spotifySummary(SpotifyAuthState.SignedIn))
        assertEquals("Spotify not connected", spotifySummary(SpotifyAuthState.Failed("no")))
    }

    @Test
    fun spotify_hasOneButtonThatHelps() {
        assertEquals(SpotifyAction.SET_UP, spotifyAccount(SpotifyAuthState.NotConfigured).action)
        assertEquals(SpotifyAction.SIGN_OUT, spotifyAccount(SpotifyAuthState.SignedIn).action)
        // The browser may have been closed without an answer.
        assertEquals(SpotifyAction.CONNECT, spotifyAccount(SpotifyAuthState.Authorizing).action)
        assertEquals("denied", spotifyAccount(SpotifyAuthState.Failed("denied")).status)
    }

    @Test
    fun tailscale_isOnlyConnectedWhenItRuns() {
        assertEquals("Connected", tailscaleWord(TailnetStatus(state = "Running")))
        assertEquals("Off", tailscaleWord(TailnetStatus()))
        assertEquals("Needs a sign-in", tailscaleWord(TailnetStatus(state = "NeedsLogin")))
        assertEquals("Not connected", tailscaleWord(TailnetStatus(state = "NeedsMachineAuth")))
        assertEquals("Not available", tailscaleWord(TailnetStatus(error = IOException("x"))))
        assertEquals(
            "Signed in, but the home server does not answer",
            tailscaleWord(TailnetStatus(state = "Running", homeFailure = HomeRelayFailure.TIMED_OUT)),
        )
    }
}
