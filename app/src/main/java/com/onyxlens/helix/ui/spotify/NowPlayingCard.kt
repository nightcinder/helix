@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.spotify

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.spotify.SpotifyDisplayNowPlaying
import com.onyxlens.helix.spotify.SpotifyViewModel
import com.onyxlens.helix.spotify.formatSpotifyDuration
import com.onyxlens.helix.spotify.resolveNowPlaying
import com.onyxlens.helix.ui.cockpit.DockTouchTarget
import com.onyxlens.helix.ui.state.TrackRecomposition
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import com.onyxlens.helix.ui.theme.CornerMedium
import com.onyxlens.helix.ui.theme.HelixAction
import com.onyxlens.helix.ui.theme.HelixControl
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixOnAction
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextStrong
import com.onyxlens.helix.ui.theme.HelixTile
import com.onyxlens.helix.ui.workspace.RowIcon
import com.onyxlens.helix.ui.workspace.tile

private val ArtSize = 72.dp
private val SmallArtSize = 48.dp
private val PlayWidth = 72.dp

/** How much of the picture's colour is in the ground. Low, so that the text on it stays readable on any picture. */
private const val TINT = 0.25f

/**
 * The song and its controls. [song] carries no position: the time row reads that itself, so that a tick draws only the
 * time. [compact] is for a panel with little height. The time goes next to the buttons then, if it is also [wide].
 */
@Composable
internal fun NowPlayingCard(
    song: SpotifyDisplayNowPlaying,
    viewModel: SpotifyViewModel,
    likes: SpotifyLikes?,
    compact: Boolean,
    wide: Boolean,
) {
    TrackRecomposition("NowPlayingCard")
    val ground = remember(song.artwork) { song.artwork?.averageColor()?.let { lerp(HelixTile, it, TINT) } }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .tile()
            .then(ground?.let { Modifier.background(it) } ?: Modifier)
            .padding(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Artwork(song.artwork, if (compact) SmallArtSize else ArtSize)
            Column(modifier = Modifier.weight(1f)) {
                SongTitle(song.title.ifBlank { "Unknown song" })
                if (song.artist.isNotBlank()) {
                    Text(
                        song.artist,
                        style = MaterialTheme.typography.bodyMedium,
                        color = HelixTextStrong,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val track = song.trackForLike
            if (likes != null && track != null) {
                LikeButton(
                    liked = song.isLiked,
                    description = if (song.isLiked) "Remove from liked songs" else "Save to liked songs",
                    enabled = track.uri !in likes.pending,
                ) { likes.onToggle(track) }
            }
        }
        if (compact && wide) {
            Row(
                modifier = Modifier.padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Transport(song.isPlaying, viewModel)
                if (song.durationMs > 0L) TimeRow(viewModel, song.durationMs, Modifier.weight(1f))
            }
        } else {
            if (song.durationMs > 0L) TimeRow(viewModel, song.durationMs)
            Row(
                modifier = Modifier.align(Alignment.CenterHorizontally),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) { Transport(song.isPlaying, viewModel) }
        }
    }
}

@Composable
private fun SongTitle(title: String) = Text(
    title,
    style = MaterialTheme.typography.bodyLarge,
    fontWeight = FontWeight.SemiBold,
    color = HelixText,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
)

@Composable
private fun Artwork(art: Bitmap?, size: Dp) {
    val shape = RoundedCornerShape(CornerMedium)
    if (art != null) {
        Image(
            bitmap = remember(art) { art.asImageBitmap() },
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(size).clip(shape),
        )
    } else {
        Box(Modifier.size(size).background(HelixControl, shape), contentAlignment = Alignment.Center) {
            Icon(HelixIcons.Music, contentDescription = null, tint = HelixTextStrong, modifier = Modifier.size(24.dp))
        }
    }
}

@Composable
private fun Transport(playing: Boolean, viewModel: SpotifyViewModel) {
    RowIcon(HelixIcons.Previous, "Previous song", onClick = viewModel::skipPrevious)
    IconButton(
        onClick = viewModel::togglePlayPause,
        shape = RoundedCornerShape(CornerMedium),
        colors = IconButtonDefaults.iconButtonColors(containerColor = HelixAction, contentColor = HelixOnAction),
        modifier = Modifier.size(PlayWidth, DockTouchTarget),
    ) {
        Icon(
            if (playing) HelixIcons.Pause else HelixIcons.Play,
            contentDescription = if (playing) "Pause" else "Play",
            modifier = Modifier.size(20.dp),
        )
    }
    RowIcon(HelixIcons.Next, "Next song", onClick = viewModel::skipNext)
}

@Composable
private fun TimeRow(viewModel: SpotifyViewModel, durationMs: Long, modifier: Modifier = Modifier) {
    TrackRecomposition("NowPlayingTime")
    val positionMs by viewModel.uiState.collectSliceWithLifecycle { state ->
        resolveNowPlaying(state.local, state.nowPlaying, state.likedTrackUris)?.positionMs ?: 0L
    }
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TimeText(positionMs.coerceAtMost(durationMs))
        SeekBar(
            fraction = (positionMs.toFloat() / durationMs).coerceIn(0f, 1f),
            onSeek = { viewModel.seekTo((it * durationMs).toLong()) },
            modifier = Modifier.weight(1f),
        )
        TimeText(durationMs)
    }
}

@Composable
private fun TimeText(ms: Long) = Text(
    formatSpotifyDuration(ms),
    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
    color = HelixTextStrong,
    maxLines = 1,
)

/** A click anywhere in its 48 dp goes to that place in the song. */
@Composable
private fun SeekBar(fraction: Float, onSeek: (Float) -> Unit, modifier: Modifier) {
    val seek by rememberUpdatedState(onSeek)
    Box(
        modifier = modifier
            .height(DockTouchTarget)
            .pointerInput(Unit) { detectTapGestures { seek((it.x / size.width).coerceIn(0f, 1f)) } }
            .semantics {
                contentDescription = "Position in the song"
                progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                setProgress { target ->
                    seek(target.coerceIn(0f, 1f))
                    true
                }
            }
            .drawBehind {
                val bar = 4.dp.toPx()
                val start = Offset(0f, (size.height - bar) / 2)
                val round = CornerRadius(bar / 2)
                drawRoundRect(TrackColor, start, Size(size.width, bar), round)
                drawRoundRect(Color.White, start, Size(size.width * fraction, bar), round)
            },
    )
}

private val TrackColor = Color.White.copy(alpha = 0.22f)

/** Null for a picture whose pixels cannot be read, such as one in graphics memory. */
private fun Bitmap.averageColor(): Color? =
    runCatching { Color(Bitmap.createScaledBitmap(this, 1, 1, true).getPixel(0, 0)).copy(alpha = 1f) }.getOrNull()

@Composable
internal fun LikeButton(liked: Boolean, description: String, enabled: Boolean, onClick: () -> Unit) {
    RowIcon(if (liked) HelixIcons.HeartFilled else HelixIcons.Heart, description, enabled, onClick)
}
