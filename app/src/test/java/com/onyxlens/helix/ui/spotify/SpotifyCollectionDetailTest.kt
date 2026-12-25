package com.onyxlens.helix.ui.spotify

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import com.onyxlens.helix.auth.InMemoryCryptoStore
import com.onyxlens.helix.spotify.LocalSessionSource
import com.onyxlens.helix.spotify.LocalSpotifyPlayer
import com.onyxlens.helix.spotify.LocalSpotifySession
import com.onyxlens.helix.spotify.OpenCollection
import com.onyxlens.helix.spotify.SpotifyAuthService
import com.onyxlens.helix.spotify.SpotifyAuthState
import com.onyxlens.helix.spotify.SpotifyClientConfig
import com.onyxlens.helix.spotify.SpotifyTrack
import com.onyxlens.helix.spotify.SpotifyUiState
import com.onyxlens.helix.spotify.SpotifyViewModel
import com.onyxlens.helix.spotify.SpotifyWebApi
import com.onyxlens.helix.ui.theme.HelixTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w700dp-h1600dp")
class SpotifyCollectionDetailTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun playlistHoldingTheSameSongTwice_showsBothRows() {
        val song = SpotifyTrack(id = "1", name = "Repeated Song", artists = "Artist", uri = "spotify:track:1")
        val other = SpotifyTrack(id = "2", name = "Other Song", artists = "Artist", uri = "spotify:track:2")
        val state = SpotifyUiState(
            auth = SpotifyAuthState.SignedIn,
            openCollection = OpenCollection(
                title = "Mix",
                contextUri = "spotify:playlist:1",
                tracks = listOf(song, other, song),
            ),
        )
        val viewModel = offlineViewModel()

        composeRule.setContent {
            HelixTheme { SpotifyPage(state, song = null, local = null, viewModel = viewModel) }
        }
        composeRule.waitForIdle()

        composeRule.onAllNodesWithText("Repeated Song").assertCountEquals(2)
    }

    /** Never signed in, so it sends no request; the drawn state comes from the test. */
    private fun offlineViewModel(): SpotifyViewModel {
        val noSession = object : LocalSessionSource {
            override fun hasNotificationAccess(): Boolean = false
            override fun isSpotifyInstalled(): Boolean = false
            override fun spotifySession(): LocalSpotifySession? = null
            override fun addChangeListener(onChange: () -> Unit): () -> Unit = {}
        }
        val store = InMemoryCryptoStore()
        val config = SpotifyClientConfig(buildClientId = "", store = store)
        val client = OkHttpClient()
        val auth = SpotifyAuthService(client, store, config, scope)
        return SpotifyViewModel(auth, SpotifyWebApi(client, auth), LocalSpotifyPlayer(noSession), config)
    }
}
