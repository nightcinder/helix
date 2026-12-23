package com.onyxlens.helix.ui.cockpit

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.onyxlens.helix.R
import com.onyxlens.helix.ui.theme.HelixText

/** Media sources the chooser can open. */
enum class MediaChoice { YOUTUBE, PLEZY, SPOTIFY }

/** Plezy and YouTube draw their own video surfaces; the chooser and Spotify slot use Helix's surface. */
fun mediaChoiceProvidesOwnSurface(choice: MediaChoice?): Boolean =
    choice == MediaChoice.PLEZY || choice == MediaChoice.YOUTUBE

/**
 * The cockpit Media slot shows a three-tile chooser (YouTube, Spotify, Plezy) until a source is picked, then hosts
 * that source: [youtube] for YouTube, [plezy] for Plezy, [helix] (Helix's native Spotify slot) for Spotify. A slim
 * bar above the source switches back to the chooser.
 */
class MediaChooserHost(
    private val plezy: EmbeddedMediaHost,
    private val helix: EmbeddedMediaHost = HelixMediaHost,
    private val youtube: EmbeddedMediaHost? = null,
) : EmbeddedMediaHost {
    override val id: String = "chooser"

    var choice: MediaChoice? by mutableStateOf(null)

    override val providesOwnVideoSurface: Boolean
        get() = mediaChoiceProvidesOwnSurface(choice)

    @Composable
    override fun isAvailable(): Boolean = true

    @Composable
    override fun hasVideo(): Boolean = when (choice) {
        MediaChoice.YOUTUBE -> youtube?.hasVideo() ?: false
        MediaChoice.PLEZY -> plezy.hasVideo()
        MediaChoice.SPOTIFY -> helix.hasVideo()
        null -> false
    }

    @Composable
    override fun Content(state: EmbeddedMediaState, modifier: Modifier) {
        val current = choice
        LaunchedEffect(current) {
            if (current != MediaChoice.YOUTUBE) {
                (youtube as? YouTubeWebViewHost)?.pausePlayback()
            }
        }
        if (current == null || (current == MediaChoice.YOUTUBE && youtube == null)) {
            MediaChooser(
                youtubeAvailable = youtube != null,
                onPick = { choice = it },
                modifier = modifier,
            )
            return
        }
        val host = when (current) {
            MediaChoice.YOUTUBE -> youtube ?: helix
            MediaChoice.PLEZY -> plezy
            MediaChoice.SPOTIFY -> helix
        }
        val labelRes = when (current) {
            MediaChoice.YOUTUBE -> R.string.media_source_youtube
            MediaChoice.PLEZY -> R.string.media_source_plezy
            MediaChoice.SPOTIFY -> R.string.media_source_spotify
        }
        Column(modifier = modifier.fillMaxSize()) {
            // While video plays the source fills the slot, so the switch bar is hidden then.
            if (!state.hasVideo) {
                SourceBar(
                    name = stringResource(labelRes),
                    onChange = { choice = null },
                )
            }
            host.Content(state, Modifier.weight(1f).fillMaxWidth())
        }
    }
}

@Composable
private fun SourceBar(name: String, onChange: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
    ) {
        Text(
            name,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = onChange) {
            Text(stringResource(R.string.media_change_source), fontSize = 14.sp, color = HelixText)
        }
    }
}

@Composable
private fun MediaChooser(
    youtubeAvailable: Boolean,
    onPick: (MediaChoice) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxSize().padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SectionLabel(stringResource(R.string.media_chooser_title))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            ChooserTile(
                label = stringResource(if (youtubeAvailable) R.string.media_source_youtube else R.string.media_source_youtube_soon),
                onClick = if (youtubeAvailable) ({ onPick(MediaChoice.YOUTUBE) }) else null,
                modifier = Modifier.weight(1f),
            )
            ChooserTile(stringResource(R.string.media_source_spotify), onClick = { onPick(MediaChoice.SPOTIFY) }, modifier = Modifier.weight(1f))
            ChooserTile(stringResource(R.string.media_source_plezy), onClick = { onPick(MediaChoice.PLEZY) }, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun ChooserTile(label: String, onClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    val enabled = onClick != null
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .heightIn(min = 88.dp)
            .clip(RoundedCornerShape(PanelCorner))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .alpha(if (enabled) 1f else 0.5f)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(8.dp),
    ) {
        Text(
            label,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            color = if (enabled) HelixText else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
