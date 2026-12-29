package com.onyxlens.helix.ui.cockpit

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleStartEffect
import com.onyxlens.helix.R
import com.onyxlens.helix.spotify.SpotifyViewModel
import com.onyxlens.helix.spotify.VideoSound
import com.onyxlens.helix.ui.parts.PanelPage
import com.onyxlens.helix.ui.parts.PanelPages
import com.onyxlens.helix.ui.parts.RailDetail
import com.onyxlens.helix.ui.parts.RailItem
import com.onyxlens.helix.ui.spotify.LocalSpotifyViewModel
import com.onyxlens.helix.ui.spotify.spotifyLine
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.workspace.RowButton
import com.onyxlens.helix.ui.workspace.RowIcon

/** Media sources the panel lists. */
enum class MediaChoice { YOUTUBE, PLEZY, SPOTIFY }

/** Plezy and YouTube draw their own video surfaces; the rail and Spotify use Helix's surface. */
fun mediaChoiceProvidesOwnSurface(choice: MediaChoice?): Boolean =
    choice == MediaChoice.PLEZY || choice == MediaChoice.YOUTUBE

/**
 * The Media panel: Plezy, YouTube and Spotify in a rail, with Spotify ([helix]) next to it. [plezy] and [youtube] need
 * the whole panel, so each opens as a page over the rail, with a way back.
 *
 * Leaving a video page, by whatever way, stops its video.
 */
class MediaChooserHost(
    private val plezy: EmbeddedMediaHost,
    private val helix: EmbeddedMediaHost = HelixMediaHost,
    private val youtube: EmbeddedMediaHost? = null,
) : EmbeddedMediaHost, VideoSound {
    override val id: String = "chooser"

    private var page by mutableStateOf<MediaChoice?>(null)

    /** Where the panel is too narrow to show Spotify next to the rail: whether Spotify is open in its place. */
    private var spotifyOpen by mutableStateOf(false)

    /** The video page that is open. Null is the rail. */
    var choice: MediaChoice?
        get() = page
        set(value) {
            val next = value?.takeIf(::mediaChoiceProvidesOwnSurface)
            if (next == page) return
            pauseVideo()
            page = next
        }

    /** The sources this build has, in the order the Media rail lists them. */
    fun availableSources(): List<MediaChoice> = buildList {
        add(MediaChoice.PLEZY)
        if (youtube != null) add(MediaChoice.YOUTUBE)
        add(MediaChoice.SPOTIFY)
    }

    /** Opens the Media tab at [source]: video pages open over the rail, Spotify returns to the rail. */
    fun openSource(source: MediaChoice) {
        if (source == MediaChoice.SPOTIFY) choice = null else choice = source
    }

    private val open: EmbeddedMediaHost?
        get() = when (page) {
            MediaChoice.YOUTUBE -> youtube
            MediaChoice.PLEZY -> plezy
            MediaChoice.SPOTIFY, null -> null
        }

    override val providesOwnVideoSurface: Boolean
        get() = mediaChoiceProvidesOwnSurface(page)

    override val pageOpen: Boolean
        get() = open != null

    @Composable
    override fun isAvailable(): Boolean = true

    @Composable
    override fun hasVideo(): Boolean = open?.hasVideo() ?: false

    override fun pauseVideo() {
        open?.pauseVideo()
    }

    override fun musicStarted() {
        open?.yieldSound()
    }

    @Composable
    override fun Content(state: EmbeddedMediaState, modifier: Modifier) {
        if (state.pageInCentre) {
            SourceList(state, modifier)
            return
        }
        PanelPages(
            page = page.takeIf { open != null },
            sameWhen = { it },
            modifier = modifier,
            pageContent = { SourcePage(it, state) },
        ) { SourceList(state, Modifier) }
    }

    @Suppress("FunctionNaming") // Compose UI conventions.
    @Composable
    private fun SourceList(state: EmbeddedMediaState, modifier: Modifier) {
        val spotify = LocalSpotifyViewModel.current
        if (spotify != null) KeepSpotifyCurrent(spotify)
        RailDetail(
            items = railItems(spotify, youtubeAvailable = youtube != null),
            selected = MediaChoice.SPOTIFY,
            onSelect = {
                spotifyOpen = it == MediaChoice.SPOTIFY
                // Spotify leaves a video that is open beside this list where it is.
                if (it != MediaChoice.SPOTIFY) choice = it
            },
            detailOpen = spotifyOpen,
            onDetailOpenChange = { show -> if (!show) spotifyOpen = false },
            backLabel = stringResource(R.string.media_chooser_title),
            modifier = modifier,
        ) { helix.Content(state, Modifier.fillMaxSize()) }
    }

    @Suppress("FunctionNaming") // Compose UI conventions.
    @Composable
    private fun SourcePage(source: MediaChoice, state: EmbeddedMediaState) {
        val host = (if (source == MediaChoice.PLEZY) plezy else youtube) ?: return
        PanelPage(
            title = sourceName(source),
            onBack = { choice = null },
            actions = {
                host.BarActions()
                if (state.canPlayVideo && state.canResize) PlaceButton(state)
            },
        ) {
            host.Content(state, Modifier.weight(1f).fillMaxWidth())
        }
    }
}

/** Enlarge in the small place, and the way back from the centre. */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun PlaceButton(state: EmbeddedMediaState) {
    if (state.placement == MediaPlacement.COMPACT) {
        RowIcon(HelixIcons.Enlarge, stringResource(R.string.media_enlarge), onClick = state.onToggleExpand)
    } else {
        RowButton(stringResource(R.string.media_shrink), of = null, onClick = state.onToggleExpand)
    }
}

@Composable
private fun railItems(spotify: SpotifyViewModel?, youtubeAvailable: Boolean): List<RailItem<MediaChoice>> {
    val music = spotify?.uiState?.collectSliceWithLifecycle { spotifyLine(it) }?.value ?: spotifyLine(null)
    return listOfNotNull(
        RailItem(MediaChoice.PLEZY, sourceName(MediaChoice.PLEZY), stringResource(R.string.media_line_plezy)),
        RailItem(MediaChoice.YOUTUBE, sourceName(MediaChoice.YOUTUBE), stringResource(R.string.media_line_youtube))
            .takeIf { youtubeAvailable },
        RailItem(MediaChoice.SPOTIFY, sourceName(MediaChoice.SPOTIFY), music),
    )
}

@Composable
private fun sourceName(source: MediaChoice): String = stringResource(
    when (source) {
        MediaChoice.PLEZY -> R.string.media_source_plezy
        MediaChoice.YOUTUBE -> R.string.media_source_youtube
        MediaChoice.SPOTIFY -> R.string.media_source_spotify
    },
)

/** Follows the music while the list is on screen: the rail names the song. */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun KeepSpotifyCurrent(viewModel: SpotifyViewModel) {
    LifecycleStartEffect(viewModel) {
        viewModel.start()
        onStopOrDispose { viewModel.stop() }
    }
}
