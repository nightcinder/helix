package com.onyxlens.helix.ui.spotify

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import com.onyxlens.helix.spotify.LocalPlayerState
import com.onyxlens.helix.spotify.SpotifyAuthState
import com.onyxlens.helix.spotify.SpotifyTab
import com.onyxlens.helix.spotify.SpotifyUiState
import com.onyxlens.helix.spotify.tokenJson
import com.onyxlens.helix.spotify.trackJson
import com.onyxlens.helix.ui.settings.CardAction
import com.onyxlens.helix.ui.settings.MediaPage as SettingsMediaPage
import com.onyxlens.helix.ui.theme.HelixTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

private const val WAIT_MS = 5_000L
private const val PLAYLISTS = "GET /v1/me/playlists"
private const val ALBUMS = "GET /v1/me/albums"
private const val LIKED = "GET /v1/me/tracks"
private const val QUEUE = "GET /v1/me/player/queue"
private const val SEARCH = "GET /v1/search"
private const val PLAYLIST_ITEMS = "GET /v1/playlists/p1/items"
private const val ALBUM_TRACKS = "GET /v1/albums/a1/tracks"

/** State/event matrix for Part 4: every Spotify page, state text/button, and Back navigation. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w700dp-h1600dp")
class SpotifyPagesMatrixTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var rig = SpotifyRig()

    @After
    fun tearDown() = rig.close()

    private fun waitFor(condition: () -> Boolean) = composeRule.waitUntil(WAIT_MS) {
        shadowOf(Looper.getMainLooper()).idle()
        condition()
    }

    private fun waitForText(text: String) = waitFor {
        composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

    private fun back() {
        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
    }

    private fun showPage() {
        val model = rig.viewModel
        composeRule.setContent { HelixTheme { SpotifyPage(model) } }
        waitFor { !model.uiState.value.isLoading }
        composeRule.waitForIdle()
    }

    @Test
    fun notSignedInStates_eachShowTrueLineAndAction() {
        rig = SpotifyRig(signedIn = false)
        var ui by mutableStateOf(SpotifyUiState(auth = SpotifyAuthState.NotConfigured))
        var local by mutableStateOf<LocalPlayerState?>(LocalPlayerState.NeedsNotificationAccess)
        val model = rig.viewModel
        composeRule.setContent { HelixTheme { SpotifyPage(ui, song = null, local = local, viewModel = model) } }

        val cases = listOf(
            Triple(SpotifyAuthState.NotConfigured, "Spotify needs a client ID first.", "Save"),
            Triple(SpotifyAuthState.SignedOut, "Connect Spotify to see your library.", "Connect Spotify"),
            Triple(
                SpotifyAuthState.Authorizing,
                "Finish signing in to Spotify in the browser.",
                "Open the browser again",
            ),
            Triple(SpotifyAuthState.Failed("Auth failed"), "Auth failed", "Connect Spotify"),
        )
        for ((auth, line, button) in cases) {
            ui = ui.copy(auth = auth)
            composeRule.waitForIdle()
            composeRule.onNodeWithText(line).assertExists()
            composeRule.onNodeWithText(button).assertExists()
            composeRule.onNodeWithText("Allow access").assertExists()
        }
        local = LocalPlayerState.LocalPlayerUnavailable(installed = true)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Allow access").assertDoesNotExist()
    }

    @Test
    fun signedInLibraryAlbumsEmptyAndFailed_haveWorkingActions() {
        rig.answers[ALBUMS] = 502 to ""
        showPage()
        composeRule.onNodeWithText("Albums").performClick()
        composeRule.onNodeWithText("Your albums could not be loaded.").assertExists()
        composeRule.onNodeWithContentDescription("Dismiss").performClick()
        composeRule.onNodeWithText("Retry").assertExists()

        rig.answers[ALBUMS] = 200 to """{"items":[]}"""
        composeRule.onNodeWithText("Retry").performClick()
        waitForText("No albums in your library")

        rig.answers[ALBUMS] =
            200 to """{"items":[{"album":{"id":"a1","name":"Discovery","artists":[{"name":"Daft Punk"}]}}]}"""
        rig.answers[ALBUM_TRACKS] = 200 to """{"items":[${trackJson("t1", "One More Time")}]}"""
        composeRule.onNodeWithContentDescription("Refresh library").performClick()
        waitForText("Discovery")
        composeRule.onNodeWithText("Discovery").performClick()
        waitForText("One More Time")
        back()
        composeRule.onNodeWithText("Discovery").assertExists()
    }

    @Test
    fun emptyPlaylist_showsPlayableNote_andSearchAlbumOpensInLibrary() {
        rig.answers[PLAYLISTS] =
            200 to """{"items":[{"id":"p1","name":"Empty","uri":"spotify:playlist:p1","items":{"total":0}}]}"""
        rig.answers[PLAYLIST_ITEMS] = 200 to """{"items":[]}"""
        val albumItem = """{"id":"a1","name":"Found Album","artists":[{"name":"Band"}]}"""
        rig.answers[SEARCH] = 200 to
            """{"tracks":{"items":[]},"albums":{"items":[$albumItem]},"playlists":{"items":[]}}"""
        rig.answers[ALBUM_TRACKS] = 200 to """{"items":[${trackJson("t2", "Track Two")}]}"""
        showPage()

        composeRule.onNodeWithText("Empty").performClick()
        waitForText("No songs here that Helix can play")
        composeRule.onNodeWithText("Play all").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Back to library").performClick()

        composeRule.onNodeWithText("Search").performClick()
        composeRule.onNode(hasSetTextAction()).performTextInput("band")
        composeRule.onNode(hasSetTextAction()).performImeAction()
        waitForText("Found Album")
        composeRule.onNodeWithText("Found Album").performClick()
        waitForText("Track Two")
        assertEquals(SpotifyTab.LIBRARY, rig.viewModel.uiState.value.selectedTab)
        back()
        composeRule.onNodeWithText("Playlists").assertExists()
    }

    @Test
    fun failedCollection_afterDismissingTopNotice_stillOffersRetry() {
        rig.answers[PLAYLISTS] =
            200 to """{"items":[{"id":"p1","name":"Broken","uri":"spotify:playlist:p1","items":{"total":2}}]}"""
        rig.answers[PLAYLIST_ITEMS] = 502 to ""
        showPage()

        composeRule.onNodeWithText("Broken").performClick()
        waitForText("The songs could not be loaded.")
        composeRule.onNodeWithContentDescription("Dismiss").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Retry").assertExists()
    }

    @Test
    fun failedLikedTab_withQueueErrorNotice_stillRetriesLiked() {
        rig.answers[LIKED] = 502 to ""
        rig.answers[QUEUE] = 502 to ""
        showPage()
        composeRule.onNodeWithText("Queue").performClick()
        waitForText("The queue could not be loaded.")
        composeRule.onNodeWithText("Liked").performClick()
        waitForText("Your liked songs could not be loaded.")

        rig.asked.clear()
        rig.answers[LIKED] = 200 to """{"items":[{"track":${trackJson("t1", "Recovered")}}]}"""
        composeRule.onNodeWithText("Retry").performClick()
        waitFor { rig.asked.isNotEmpty() }
        assertTrue("Expected Liked reload, got ${rig.asked}", rig.asked.any { it.startsWith(LIKED) })
    }

    @Test
    fun settingsMediaPage_authorizingState_keepsActionEnabled() {
        rig = SpotifyRig(signedIn = false)
        val model = rig.viewModel
        model.signIn {}
        waitFor { model.uiState.value.auth == SpotifyAuthState.Authorizing }
        composeRule.setContent { HelixTheme { SettingsMediaPage(model, onOpenAdvanced = {}) } }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(CardAction.SIGN_IN.label).assertIsEnabled()
    }

    @Test
    fun unauthorizedNotice_onlyNamesActionsPresentOnSpotifyPage() {
        rig.answers[SEARCH] = 401 to ""
        rig.answers["POST /api/token"] = 200 to tokenJson("access-2")
        showPage()
        composeRule.onNodeWithText("Search").performClick()
        composeRule.onNode(hasSetTextAction()).performTextInput("x")
        composeRule.onNode(hasSetTextAction()).performImeAction()
        waitFor { rig.viewModel.uiState.value.message != null }
        val message = checkNotNull(rig.viewModel.uiState.value.message)
        assertTrue("Expected sign-in message, got: $message", "sign-in" in message.lowercase())
        if ("sign out" in message.lowercase()) {
            composeRule.onNodeWithText("Sign out", substring = true, ignoreCase = true).assertExists()
        }
    }
}
