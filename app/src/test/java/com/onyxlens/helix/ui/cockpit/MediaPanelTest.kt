package com.onyxlens.helix.ui.cockpit

import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.ui.theme.HelixTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Media panel: the list with Spotify beside it, the video pages over it, and what stops a video. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1000dp-h700dp")
class MediaPanelTest {
    @get:Rule
    val composeRule = createComposeRule()

    private class Source(override val id: String) : EmbeddedMediaHost {
        var pauses = 0
        var yields = 0
        override val providesOwnVideoSurface = true

        @Composable
        override fun isAvailable() = true

        @Composable
        override fun hasVideo() = false

        @Composable
        override fun Content(state: EmbeddedMediaState, modifier: Modifier) = Text("$id page", modifier)

        override fun pauseVideo() {
            pauses++
        }

        override fun yieldSound() {
            yields++
        }

        @Composable
        override fun BarActions() {
            Text("Skip sponsors", Modifier.width(130.dp))
            Text("Previous page", Modifier.width(110.dp))
        }
    }

    private val plezy = Source("plezy")
    private val youtube = Source("youtube")
    private val spotify = Source("spotify")
    private val panel = MediaChooserHost(plezy, spotify, youtube)
    private var toggles = 0
    private var placement by mutableStateOf(MediaPlacement.COMPACT)
    private var pageInCentre by mutableStateOf(false)
    private var canResize by mutableStateOf(true)
    private var canPlayVideo by mutableStateOf(true)

    private fun show() = composeRule.setContent {
        HelixTheme {
            panel.Content(
                EmbeddedMediaState(
                    placement = placement,
                    hasVideo = false,
                    canPlayVideo = canPlayVideo,
                    onOpenSettings = {},
                    onToggleExpand = { toggles++ },
                    pageInCentre = pageInCentre,
                    canResize = canResize,
                ),
                Modifier,
            )
        }
    }

    private fun click(text: String) {
        composeRule.onNodeWithText(text).performClick()
        composeRule.waitForIdle()
    }

    private fun back() {
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun spotifyStandsBesideTheList_andAVideoSourceOpensOverItWithAWayBack() {
        show()
        composeRule.onNodeWithText("spotify page").assertIsDisplayed()
        composeRule.onNodeWithText("Movies and shows").assertIsDisplayed()

        click("YouTube")
        composeRule.onNodeWithText("youtube page").assertIsDisplayed()
        composeRule.onNodeWithText("spotify page").assertDoesNotExist()

        back()
        composeRule.onNodeWithText("spotify page").assertIsDisplayed()
        assertNull(panel.choice)
        assertEquals(1, youtube.pauses)
    }

    @Test
    @Config(qualifiers = "w245dp-h700dp")
    fun inTheNarrowColumnOfTheGlasses_everyButtonOfTheBarIsInReach() {
        panel.choice = MediaChoice.YOUTUBE
        show()
        composeRule.onNodeWithText("YouTube").assertIsDisplayed()
        composeRule.onNodeWithText("Skip sponsors").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Enlarge").assertIsDisplayed().assertWidthIsAtLeast(48.dp)
    }

    @Test
    fun leavingPlezy_stopsIt() {
        show()
        click("Plezy")
        back()
        assertEquals(1, plezy.pauses)
        assertEquals(0, youtube.pauses)
    }

    @Test
    fun enlargeAndShrink_followWhatTheLayoutOffers() {
        show()
        click("Plezy")
        composeRule.onNodeWithContentDescription("Enlarge").performClick()
        assertEquals(1, toggles)

        canResize = false
        composeRule.onNodeWithContentDescription("Enlarge").assertDoesNotExist()
        canResize = true
        canPlayVideo = false
        composeRule.onNodeWithContentDescription("Enlarge").assertDoesNotExist()

        canPlayVideo = true
        placement = MediaPlacement.CENTER
        click("Shrink")
        assertEquals(2, toggles)
    }

    @Test
    fun withThePageInTheCentre_thisPlaceShowsTheList_andKeepsTheVideo() {
        show()
        click("YouTube")
        pageInCentre = true
        composeRule.onNodeWithText("youtube page").assertDoesNotExist()
        click("Spotify")
        assertEquals(MediaChoice.YOUTUBE, panel.choice)
        assertEquals(0, youtube.pauses)

        click("Plezy")
        assertEquals(MediaChoice.PLEZY, panel.choice)
        assertEquals(1, youtube.pauses)
    }

    @Test
    fun theMusicStopsTheVideoThatIsOpen() {
        panel.musicStarted()
        panel.choice = MediaChoice.PLEZY
        panel.musicStarted()
        assertEquals(1, plezy.yields)
        assertEquals(0, youtube.yields)
    }
}
