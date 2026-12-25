package com.onyxlens.helix.ui.panels

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.onyxlens.helix.ui.cockpit.CompactSlotKind
import com.onyxlens.helix.ui.cockpit.EmbeddedMediaHost
import com.onyxlens.helix.ui.cockpit.EmbeddedMediaState
import com.onyxlens.helix.ui.cockpit.MediaPlacement
import com.onyxlens.helix.ui.cockpit.MediaSlotMode
import com.onyxlens.helix.ui.cockpit.mediaAfterPress
import com.onyxlens.helix.ui.cockpit.mediaSlotLayout
import com.onyxlens.helix.ui.spatial.UrxrCenterSlot
import com.onyxlens.helix.ui.spatial.UrxrRightSlot
import com.onyxlens.helix.ui.spatial.urxrCockpitLayout
import com.onyxlens.helix.ui.theme.HelixTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Placement rules for Media and Settings in Full Space, glasses and MediaArea. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1000dp-h700dp")
class SettingsMediaPlacementTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun fullSpace_dockMedia_whileWatching_closesMediaAndTheVideo() {
        assertFalse("lit by the video and by Media", mediaAfterPress(mediaVisible = true, watching = true))
        assertFalse("lit by the video alone", mediaAfterPress(mediaVisible = false, watching = true))
        assertFalse(mediaAfterPress(mediaVisible = true, watching = false))
        assertTrue(mediaAfterPress(mediaVisible = false, watching = false))
    }

    @Test
    fun fullSpace_mediaSlotLayout_keepsMediaRailNextToEnlargedVideoWithoutStream() {
        val watchingIdle = mediaSlotLayout(
            mode = MediaSlotMode.WATCHING,
            mediaVisible = true,
            available = true,
            hostProvidesOwnSurface = true,
            streaming = false,
        )
        assertEquals(CompactSlotKind.CONTENT, watchingIdle.compact)
        assertTrue(watchingIdle.centerHostContent)
        assertFalse(watchingIdle.streamInSlot)

        val watchingStreaming = mediaSlotLayout(
            mode = MediaSlotMode.WATCHING,
            mediaVisible = true,
            available = true,
            hostProvidesOwnSurface = true,
            streaming = true,
        )
        assertEquals(CompactSlotKind.NONE, watchingStreaming.compact)
        assertTrue(watchingStreaming.centerHostContent)
        assertTrue(watchingStreaming.streamInSlot)
    }

    @Test
    fun urxrGlasses_settingsTakeRightColumnBesideVideoOrOverMedia() {
        val besideVideo = urxrCockpitLayout(
            terminalRequested = true,
            workspaceRequested = true,
            mediaOpen = true,
            mediaExpanded = false,
            hasVideo = true,
            settingsOpen = true,
        )
        assertEquals(UrxrCenterSlot.MEDIA, besideVideo.center)
        assertEquals(UrxrRightSlot.SETTINGS, besideVideo.right)

        val besideExpanded = urxrCockpitLayout(
            terminalRequested = true,
            workspaceRequested = true,
            mediaOpen = true,
            mediaExpanded = true,
            hasVideo = false,
            settingsOpen = true,
            railBesideVideo = true,
        )
        assertEquals(UrxrCenterSlot.MEDIA, besideExpanded.center)
        assertEquals(UrxrRightSlot.SETTINGS, besideExpanded.right)

        val overCompactMedia = urxrCockpitLayout(
            terminalRequested = true,
            workspaceRequested = true,
            mediaOpen = true,
            mediaExpanded = false,
            hasVideo = false,
            settingsOpen = true,
        )
        assertEquals(UrxrCenterSlot.MOONLIGHT, overCompactMedia.center)
        assertEquals(UrxrRightSlot.SETTINGS, overCompactMedia.right)
    }

    @Test
    fun mediaArea_showsMediaSettingsWhenListIsShown_andHidesItOverFullVideo() {
        var opened = 0
        val videoHost = object : EmbeddedMediaHost {
            override val id = "video"
            override val providesOwnVideoSurface = true

            @Composable
            override fun isAvailable() = true

            @Composable
            override fun hasVideo() = true

            @Composable
            override fun Content(state: EmbeddedMediaState, modifier: Modifier) = Text("slot", modifier)
        }
        composeRule.setContent {
            HelixTheme {
                MediaArea(
                    host = videoHost,
                    state = EmbeddedMediaState(
                        placement = MediaPlacement.COMPACT,
                        hasVideo = true,
                        canPlayVideo = true,
                        pageInCentre = true,
                        onOpenSettings = { opened++ },
                        onToggleExpand = {},
                    ),
                )
            }
        }
        composeRule.onNodeWithText("Media settings").performClick()
        assertEquals(1, opened)
    }
}
