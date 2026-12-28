package com.onyxlens.helix.ui.spotify

import android.content.Intent
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import com.onyxlens.helix.spotify.SpotifyAuthState
import com.onyxlens.helix.spotify.trackJson
import com.onyxlens.helix.ui.cockpit.MusicSlot
import com.onyxlens.helix.ui.parts.RailDetail
import com.onyxlens.helix.ui.parts.RailItem
import com.onyxlens.helix.ui.theme.HelixTheme
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

private const val PLAYLISTS = "GET /v1/me/playlists"
private const val WAIT_MS = 5_000L
private const val POLL_ANSWER_MS = 20L

/** What the Spotify page shows in each state, and what a click asks of Spotify. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w700dp-h1600dp")
class SpotifyPageTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var rig = SpotifyRig()

    @After
    fun tearDown() = rig.close()

    /** The answers come from another thread, and the main thread only takes them when it is told to. */
    private fun waitFor(condition: () -> Boolean) = composeRule.waitUntil(WAIT_MS) {
        shadowOf(Looper.getMainLooper()).idle()
        condition()
    }

    private fun show() {
        val model = rig.viewModel
        composeRule.setContent { HelixTheme { SpotifyPage(model) } }
        waitFor { !model.uiState.value.isLoading }
        composeRule.waitForIdle()
    }

    private fun waitForText(text: String) = waitFor {
        composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

    private fun waitForCall(call: String) = waitFor { call in rig.asked }

    private fun startedActivity(): Intent? = shadowOf(composeRule.activity).nextStartedActivity

    private fun playsHere() {
        rig.source.session = rig.session
    }

    private fun onePlaylist() {
        rig.answers[PLAYLISTS] =
            200 to """{"items":[{"id":"p1","name":"Mix","uri":"spotify:playlist:p1","items":{"total":2}}]}"""
        rig.answers["GET /v1/playlists/p1/items"] =
            200 to """{"items":[{"item":${trackJson("t1", "First")}},{"item":${trackJson("t2", "Second")}}]}"""
    }

    @Test
    fun theSongAndItsButtons_driveTheMusicOnThisDevice() {
        playsHere()
        show()
        composeRule.onNodeWithText("Title").assertExists()
        composeRule.onNodeWithText("Artist").assertExists()
        composeRule.onNodeWithText("0:01").assertExists()
        composeRule.onNodeWithText("3:20").assertExists()

        composeRule.onNodeWithContentDescription("Pause").performClick()
        composeRule.onNodeWithContentDescription("Play").performClick()
        composeRule.onNodeWithContentDescription("Next song").performClick()
        composeRule.onNodeWithContentDescription("Previous song").performClick()
        assertEquals(listOf("pause", "play", "next", "previous"), rig.session.calls)
    }

    @Test
    fun aClickInTheTimeBar_goesToThatPlace() {
        playsHere()
        show()
        val bar = composeRule.onNodeWithContentDescription("Position in the song")
        bar.performTouchInput { click(Offset(width / 2f, height / 2f)) }
        composeRule.waitForIdle()
        val asked = rig.session.calls.single().removePrefix("seek:").toLong()
        assertTrue("$asked", asked in 98_000L..102_000L)
        bar.performSemanticsAction(SemanticsActions.SetProgress) { it(0.25f) }
        assertEquals("seek:50000", rig.session.calls.last())
    }

    @Test
    fun withoutASignIn_theSongIsStillThere_withoutAHeart() {
        rig = SpotifyRig(signedIn = false)
        playsHere()
        show()
        composeRule.onNodeWithContentDescription("Pause").assertExists()
        composeRule.onNodeWithText("Connect Spotify to see your library.").assertExists()
        composeRule.onNodeWithContentDescription("Save to liked songs").assertDoesNotExist()
        composeRule.onNodeWithText("Library").assertDoesNotExist()
    }

    @Test
    fun connect_opensTheBrowser_andCanStartAgain() {
        rig = SpotifyRig(signedIn = false)
        show()
        composeRule.onNodeWithText("Connect Spotify").performClick()
        waitForText("Open the browser again")
        assertEquals("accounts.spotify.com", startedActivity()?.data?.host)
        composeRule.onNodeWithText("Open the browser again").performClick()
        composeRule.waitForIdle()
        assertEquals("accounts.spotify.com", startedActivity()?.data?.host)
    }

    @Test
    fun noClientId_asksForItInPlace_andSaysWhenItIsWrong() {
        rig = SpotifyRig(signedIn = false, clientId = "")
        show()
        composeRule.onNodeWithText("Spotify needs a client ID first.").assertExists()
        composeRule.onNodeWithText("Save").assertIsNotEnabled()
        composeRule.onNode(hasSetTextAction()).performTextInput("no!")
        composeRule.onNodeWithText("Save").performClick()
        waitForText("Invalid Spotify client id")
        composeRule.onNodeWithText("Retry").assertDoesNotExist()

        rig.viewModel.setClientIdOverride("0123456789abcdef")
        waitForText("Connect Spotify")
        assertNull(rig.viewModel.uiState.value.message)
    }

    @Test
    fun withoutAccess_asksForIt_andKeepsTheLibrary() {
        rig.source.access = false
        onePlaylist()
        show()
        composeRule.onNodeWithText("Mix").assertExists()
        composeRule.onNodeWithText("Allow access").performClick()
        assertEquals(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS, startedActivity()?.action)
    }

    @Test
    fun withoutTheApp_offersTheStore() {
        rig.source.installed = false
        show()
        composeRule.onNodeWithText("The Spotify app is not on this device.").assertExists()
        composeRule.onNodeWithText("Get Spotify").performClick()
        assertNotNull(startedActivity())
    }

    @Test
    fun nothingPlaying_saysSo() {
        show()
        composeRule.onNodeWithText("Nothing playing").assertExists()
        composeRule.onNodeWithText("Open Spotify").assertExists()
        composeRule.onNodeWithText("No playlists in your library").assertExists()
    }

    @Test
    fun aPlaylist_opens_playsASongInIt_andGoesBack() {
        onePlaylist()
        show()
        composeRule.onNodeWithText("2 songs").assertExists()
        composeRule.onNodeWithText("Mix").performClick()
        waitForText("Second")
        composeRule.onNodeWithText("Second").performClick()
        waitForCall(
            """PUT /v1/me/player/play {"context_uri":"spotify:playlist:p1","offset":{"uri":"spotify:track:t2"}}""",
        )
        composeRule.onNodeWithText("Play all").performClick()
        waitForCall("""PUT /v1/me/player/play {"context_uri":"spotify:playlist:p1"}""")
        composeRule.onNodeWithContentDescription("Back to library").performClick()
        composeRule.onNodeWithText("Playlists").assertExists()
        composeRule.onNodeWithText("Second").assertDoesNotExist()
    }

    @Test
    fun aHeartAndTheQueue_eachDoOneThing() {
        onePlaylist()
        show()
        composeRule.onNodeWithText("Mix").performClick()
        waitForText("First")
        composeRule.onNodeWithContentDescription("Like First").performClick()
        waitFor { "spotify:track:t1" in rig.viewModel.uiState.value.likedTrackUris }
        composeRule.onNodeWithContentDescription("Unlike First").assertExists()

        composeRule.onNodeWithContentDescription("Add Second to the queue").performClick()
        waitForCall("POST /v1/me/player/queue")
        waitFor { "spotify:track:t2" in rig.viewModel.uiState.value.justQueuedUris }
        composeRule.onNodeWithContentDescription("Second was added to the queue").assertExists()
        assertTrue(rig.asked.none { it.startsWith("PUT /v1/me/player/play") })
    }

    @Test
    fun aListThatFails_hasOneRetry_andComesBack() {
        rig.answers[PLAYLISTS] = 502 to ""
        show()
        composeRule.onNodeWithText("Your playlists could not be loaded.").assertExists()
        composeRule.onNodeWithText("No playlists in your library").assertDoesNotExist()
        assertEquals(1, composeRule.onAllNodesWithText("Retry").fetchSemanticsNodes().size)

        // Without the line on top, the place of the list has the Retry.
        composeRule.onNodeWithContentDescription("Dismiss").performClick()
        assertEquals(1, composeRule.onAllNodesWithText("Retry").fetchSemanticsNodes().size)
        onePlaylist()
        composeRule.onNodeWithText("Retry").performClick()
        waitForText("Mix")
        composeRule.onNodeWithText("Retry").assertDoesNotExist()
    }

    @Test
    fun search_worksFromTheKeyboardAndWithAClick() {
        rig.answers["GET /v1/search"] = 200 to """{"tracks":{"items":[${trackJson("t9", "Found")}]}}"""
        show()
        composeRule.onNodeWithText("Search").performClick()
        composeRule.onNodeWithContentDescription("Search Spotify").assertIsNotEnabled()
        composeRule.onNode(hasSetTextAction()).performTextInput("found")
        composeRule.onNode(hasSetTextAction()).performImeAction()
        waitForText("Found")

        rig.answers["GET /v1/search"] = 200 to "{}"
        composeRule.onNodeWithContentDescription("Search Spotify").assertIsEnabled().performClick()
        waitForText("Nothing matches found")
        composeRule.onNodeWithContentDescription("Clear search").performClick()
        composeRule.onNodeWithText("Nothing matches found").assertDoesNotExist()
    }

    @Test
    fun emptyLists_sayWhatIsEmpty() {
        show()
        composeRule.onNodeWithText("Liked").performClick()
        composeRule.onNodeWithText("No liked songs yet").assertExists()
        composeRule.onNodeWithText("Queue").performClick()
        waitForText("The queue is empty")
        assertEquals(SpotifyAuthState.SignedIn, rig.viewModel.uiState.value.auth)
    }

    @Test
    fun aLikedSong_playsWithAClick_andTheQueueShowsWhatIsNext() {
        rig.answers["GET /v1/me/tracks"] = 200 to """{"items":[{"track":${trackJson("t1", "First")}}]}"""
        rig.answers["GET /v1/me/player/queue"] = 200 to """{"queue":[${trackJson("t2", "Second")}]}"""
        show()
        composeRule.onNodeWithText("Liked").performClick()
        waitForText("First")
        composeRule.onNodeWithContentDescription("Unlike First").assertExists()
        composeRule.onNodeWithText("First").performClick()
        waitFor { rig.asked.any { it.startsWith("PUT /v1/me/player/play") && "spotify:track:t1" in it } }
        composeRule.onNodeWithContentDescription("Add First to the queue").performClick()
        waitForCall("POST /v1/me/player/queue")

        composeRule.onNodeWithText("Queue").performClick()
        waitForText("1 song up next")
        composeRule.onNodeWithText("Second").assertExists()
        composeRule.onNodeWithContentDescription("Add Second to the queue").assertDoesNotExist()
    }

    @Test
    fun inAnyColumn_theTimeAndItsBarAreThere() {
        playsHere()
        var size by mutableStateOf(DpSize(700.dp, 900.dp))
        val model = rig.viewModel
        composeRule.setContent { HelixTheme { SpotifyPage(model, Modifier.size(size)) } }
        for (width in listOf(245.dp, 399.dp, 400.dp, 700.dp)) for (height in listOf(200.dp, 500.dp, 900.dp)) {
            size = DpSize(width, height)
            composeRule.waitForIdle()
            composeRule.onNodeWithText("0:01").assertIsDisplayed()
            composeRule.onNodeWithText("3:20").assertIsDisplayed()
            val bar = composeRule.onNodeWithContentDescription("Position in the song").getUnclippedBoundsInRoot()
            assertTrue("$width x $height: ${bar.right - bar.left}", bar.right - bar.left >= 80.dp)
        }
    }

    @Test
    fun inALowPanel_theSongScrollsAway_andTheListHasThePage() {
        playsHere()
        onePlaylist()
        val model = rig.viewModel
        composeRule.setContent { HelixTheme { SpotifyPage(model, Modifier.size(700.dp, 200.dp)) } }
        waitForText("Mix")
        composeRule.onNodeWithText("Mix").assertIsNotDisplayed()
        val page = composeRule.onAllNodes(hasScrollAction()).onFirst()
        page.performTouchInput { swipeUp() }
        composeRule.onNodeWithText("Mix").assertIsDisplayed()
        composeRule.onNodeWithText("Title").assertIsNotDisplayed()
        page.performTouchInput { swipeDown() }
        composeRule.onNodeWithText("Title").assertIsDisplayed()
    }

    @Test
    fun back_leavesThePlaylistBeforeThePage() {
        onePlaylist()
        var width by mutableStateOf(700.dp)
        var open by mutableStateOf(true)
        val model = rig.viewModel
        composeRule.setContent {
            HelixTheme {
                RailDetail(
                    items = listOf(RailItem(1, "Spotify", "Music")),
                    selected = 1,
                    onSelect = {},
                    detailOpen = open,
                    onDetailOpenChange = { open = it },
                    backLabel = "Media",
                    modifier = Modifier.width(width),
                ) { SpotifyPage(model) }
            }
        }
        for (each in listOf(700.dp, 300.dp)) {
            width = each
            waitForText("Mix")
            composeRule.onNodeWithText("Mix").performClick()
            waitForText("Second")
            back()
            composeRule.onNodeWithText("Second").assertDoesNotExist()
            composeRule.onNodeWithText("Playlists").assertExists()
            assertTrue(open)
        }
        back()
        assertFalse(open)
    }

    private fun back() {
        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
    }

    @Test
    fun aWait_countsDown_andRetryWaitsWithIt() {
        rig.answers["GET /v1/search"] = 429 to ""
        show()
        composeRule.onNodeWithText("Search").performClick()
        composeRule.onNode(hasSetTextAction()).performTextInput("found")
        composeRule.onNode(hasSetTextAction()).performImeAction()
        waitForText("Spotify wants a pause. Try again in 0:30.")
        composeRule.onNodeWithText("Retry").assertIsNotEnabled()

        rig.steadyMs.addAndGet(12_000)
        waitForText("Spotify wants a pause. Try again in 0:18.")
        composeRule.onNodeWithText("Retry").assertIsNotEnabled()

        rig.steadyMs.addAndGet(18_000)
        waitForText("Spotify wanted a pause. You can try again now.")
        rig.answers["GET /v1/search"] = 200 to """{"tracks":{"items":[${trackJson("t9", "Found")}]}}"""
        composeRule.onNodeWithText("Retry").assertIsEnabled().performClick()
        waitForText("Found")
    }

    @Test
    fun aLongPlaylist_saysHowMuchOfItIsShown() {
        assertEquals("50 of 200 songs", collectionCount(read = 50, all = 200))
        assertEquals("1 song", collectionCount(read = 1, all = 1))
        assertEquals("50 songs", collectionCount(read = 50, all = null))
    }

    @Test
    fun inTheBackground_nothingIsAsked_andAfterItAtOnce() {
        val model = rig.viewModel
        composeRule.setContent { HelixTheme { MusicSlot(model) } }
        waitFor { !model.uiState.value.isLoading }
        fun polls(seconds: Long): Int {
            rig.asked.clear()
            repeat(seconds.toInt()) {
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
                Thread.sleep(POLL_ANSWER_MS)
            }
            return rig.asked.count { it.endsWith("currently-playing") }
        }
        assertTrue(polls(12) > 0)
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertEquals(0, polls(20))
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        waitFor { rig.asked.count { it.endsWith("currently-playing") } >= 1 }
        repeat(2) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            Thread.sleep(POLL_ANSWER_MS)
        }
        assertEquals(1, rig.asked.count { it.endsWith("currently-playing") })
    }
}
