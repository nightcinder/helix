package com.onyxlens.helix.ui.cockpit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import com.onyxlens.helix.ui.spotify.LocalSpotifyViewModel

/**
 * The cockpit's media slot hosts any content provider through this one interface: Helix's own media UI (the default,
 * [HelixMediaHost]), or an embedded client such as a Flutter add-to-app FlutterView or another module's Compose UI.
 * An embedded view is wrapped in the host's [Content] with an AndroidView / Fragment container; the cockpit decides
 * only WHERE the host goes (see [mediaSlotLayout]), never what is inside it.
 */
@Stable
interface EmbeddedMediaHost {
    /** Stable id, e.g. "helix", "plezy", "arvio". */
    val id: String

    /**
     * True when the host draws its own video (an embedded client with its own player surface). The cockpit gives
     * [Content] the whole slot, including the video area.
     */
    val providesOwnVideoSurface: Boolean

    /** Whether there is anything to show (providers signed in or the embedded client installed). */
    @Composable
    fun isAvailable(): Boolean

    /** Whether video is playing, which moves the slot from the music state to the video states. */
    @Composable
    fun hasVideo(): Boolean

    /** The slot content for [state]. Compact slot, expanded centre and the swap state all call this. */
    @Composable
    fun Content(state: EmbeddedMediaState, modifier: Modifier)

    /** A video page is open, with its own bar. Only the Media panel's chooser has pages. */
    val pageOpen: Boolean get() = false

    /** Stops the video: it is about to leave the screen. */
    fun pauseVideo() = Unit

    /** Stops the video because something else takes the sound. Its page stays on screen. */
    fun yieldSound() = pauseVideo()

    /** What the host adds to the bar over its page. */
    @Suppress("FunctionNaming") // Compose UI conventions.
    @Composable
    fun BarActions() = Unit
}

/** Where the host currently sits: the small slot under the centre panel, or the expanded centre slot. */
enum class MediaPlacement { COMPACT, CENTER }

@Immutable
data class EmbeddedMediaState(
    val placement: MediaPlacement,
    /** Video is playing right now (always false in 2D Home Space dialogs, which cannot show video). */
    val hasVideo: Boolean,
    /** False in Home Space: video needs Full Space. */
    val canPlayVideo: Boolean,
    val onOpenSettings: () -> Unit,
    /** Expand from the compact slot to the centre, or shrink back. */
    val onToggleExpand: () -> Unit,
    /** The video page is in the centre, so this compact place shows the list of sources instead. */
    val pageInCentre: Boolean = false,
    /** The layout offers Enlarge (compact) or Shrink (centre) here. */
    val canResize: Boolean = true,
)

/** Default implementation: Helix's own Spotify slot (music-only). */
object HelixMediaHost : EmbeddedMediaHost {
    override val id: String = "helix"
    override val providesOwnVideoSurface: Boolean = false

    @Composable
    override fun isAvailable(): Boolean = LocalSpotifyViewModel.current != null

    @Composable
    override fun hasVideo(): Boolean = false

    @Composable
    override fun Content(state: EmbeddedMediaState, modifier: Modifier) {
        MusicSlot(
            spotifyViewModel = LocalSpotifyViewModel.current,
            modifier = modifier,
        )
    }
}

/** The host the cockpit uses. Defaults to Helix's own media UI; provide another to embed an external client. */
val LocalEmbeddedMediaHost = staticCompositionLocalOf<EmbeddedMediaHost> { HelixMediaHost }

// ---------------------------------------------------------------------------------------------
// Layout logic (pure, unit tested)
// ---------------------------------------------------------------------------------------------

/** What the small slot panel under the centre panel holds. */
enum class CompactSlotKind {
    NONE,

    /** Music state: the host's content fills a [compact] panel. */
    CONTENT,

    /** Video (mini) with the host's own surface: the host fills a video-height panel. */
    CONTENT_WITH_VIDEO,
}

data class MediaSlotLayout(
    val compact: CompactSlotKind,
    /** Host content layered in the centre panel (expanded / watching state). */
    val centerHostContent: Boolean,
    /** The Moonlight stream drops into the small slot with a Swap back button. */
    val streamInSlot: Boolean,
)

/** Whether Media is open after a press on its button, which is also lit for a watched video: one press ends both. */
fun mediaAfterPress(mediaVisible: Boolean, watching: Boolean): Boolean = !mediaVisible && !watching

/**
 * Pure placement rules for the three positions: compact slot, centre (expanded) and the swap-with-Moonlight state.
 * [mediaVisible] is the dock Media toggle, [available] whether the host has anything to show, [streaming] whether a
 * stream is under way. Without one there is nothing to swap with, so the small slot keeps Media next to the video.
 */
fun mediaSlotLayout(
    mode: MediaSlotMode,
    mediaVisible: Boolean,
    available: Boolean,
    hostProvidesOwnSurface: Boolean,
    streaming: Boolean,
): MediaSlotLayout {
    val watching = mode == MediaSlotMode.WATCHING
    val compact = when {
        (watching && streaming) || !mediaVisible || !available -> CompactSlotKind.NONE
        watching -> CompactSlotKind.CONTENT
        mode == MediaSlotMode.MUSIC -> CompactSlotKind.CONTENT
        hostProvidesOwnSurface -> CompactSlotKind.CONTENT_WITH_VIDEO
        else -> CompactSlotKind.NONE
    }
    return MediaSlotLayout(
        compact = compact,
        centerHostContent = watching,
        streamInSlot = watching && streaming,
    )
}
