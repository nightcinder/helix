@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.spotify

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.spotify.SpotifyAlbum
import com.onyxlens.helix.spotify.SpotifyPlaylist
import com.onyxlens.helix.spotify.SpotifyTrack
import com.onyxlens.helix.spotify.SpotifyViewModel
import com.onyxlens.helix.ui.theme.CornerSmall
import com.onyxlens.helix.ui.theme.HelixAction
import com.onyxlens.helix.ui.theme.HelixControl
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import com.onyxlens.helix.ui.theme.HelixTextStrong
import com.onyxlens.helix.ui.workspace.RowButton
import com.onyxlens.helix.ui.workspace.RowIcon
import com.onyxlens.helix.ui.workspace.tile

/** A list of tiles that scrolls to the end of the panel. */
@Composable
internal fun TileList(modifier: Modifier = Modifier, content: LazyListScope.() -> Unit) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
        content = content,
    )
}

/**
 * Songs, one tile each. The place in the list is part of the key, because a playlist and a queue may hold the same song
 * more than once.
 */
internal fun LazyListScope.songRows(
    songs: List<SpotifyTrack>,
    marks: SongMarks,
    viewModel: SpotifyViewModel,
    canQueue: Boolean = true,
    onPlay: (SpotifyTrack) -> Unit = { viewModel.playTrack(it) },
) {
    items(songs.size, key = { "$it-${songs[it].uri}" }) { index ->
        val song = songs[index]
        SongRow(song, marks, onPlay = { onPlay(song) }) {
            val liked = song.uri in marks.liked
            LikeButton(
                liked = liked,
                description = if (liked) "Unlike ${song.name}" else "Like ${song.name}",
                enabled = song.uri !in marks.pendingLikes,
            ) { viewModel.toggleLike(song) }
            if (canQueue) {
                val added = song.uri in marks.justQueued
                RowIcon(
                    if (added) HelixIcons.Check else HelixIcons.Add,
                    if (added) "${song.name} was added to the queue" else "Add ${song.name} to the queue",
                    enabled = !added && song.uri !in marks.pendingQueues,
                ) { viewModel.addToQueue(song) }
            }
        }
    }
}

@Composable
private fun SongRow(
    song: SpotifyTrack,
    marks: SongMarks,
    onPlay: () -> Unit,
    actions: @Composable RowScope.() -> Unit,
) = MediaTile(
    icon = HelixIcons.Music,
    title = song.name,
    titleColor = if (song.uri == marks.playing) HelixAction else HelixText,
    subtitle = song.artists.ifBlank { song.album },
    clickLabel = "Play ${song.name}",
    onClick = onPlay,
    actions = actions,
)

/** [onOpen] is what has to happen before the songs can be seen. */
@Composable
internal fun PlaylistRow(
    playlist: SpotifyPlaylist,
    viewModel: SpotifyViewModel,
    onOpen: () -> Unit = {},
) = CollectionRow(
    icon = HelixIcons.Music,
    title = playlist.name,
    subtitle = playlist.trackCount?.let(::songCount) ?: playlist.owner,
    onOpen = {
        onOpen()
        viewModel.openPlaylist(playlist)
    },
    onPlay = { viewModel.playPlaylist(playlist) },
)

/** [onOpen] is what has to happen before the songs can be seen. */
@Composable
internal fun AlbumRow(
    album: SpotifyAlbum,
    viewModel: SpotifyViewModel,
    onOpen: () -> Unit = {},
) = CollectionRow(
    icon = HelixIcons.Disc,
    title = album.name,
    subtitle = album.artists,
    onOpen = {
        onOpen()
        viewModel.openAlbum(album)
    },
    onPlay = { viewModel.playAlbum(album) },
)

/** Helix reads the first [read] songs of a long playlist or album. "Play all" plays the rest too. */
internal fun collectionCount(read: Int, all: Int?): String =
    if (all != null && all > read) "$read of ${songCount(all)}" else songCount(read)

internal fun songCount(count: Int): String = if (count == 1) "1 song" else "$count songs"

@Composable
private fun CollectionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
) = MediaTile(icon, title, HelixText, subtitle, clickLabel = "Open $title", onClick = onOpen) {
    RowIcon(HelixIcons.Play, "Play $title", onClick = onPlay)
}

@Composable
private fun MediaTile(
    icon: ImageVector,
    title: String,
    titleColor: Color,
    subtitle: String,
    clickLabel: String,
    onClick: () -> Unit,
    actions: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .tile()
            .clickable(role = Role.Button, onClickLabel = clickLabel, onClick = onClick)
            .padding(start = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            Modifier.size(40.dp).background(HelixControl, RoundedCornerShape(CornerSmall)),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, contentDescription = null, tint = HelixTextStrong, modifier = Modifier.size(20.dp)) }
        Column(modifier = Modifier.weight(1f).padding(start = 8.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = titleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = HelixTextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        actions()
    }
}

/** A line in the place of a list, with one thing to do about it. */
@Composable
internal fun ListNote(text: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(modifier = Modifier.padding(vertical = 8.dp)) {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = HelixTextSecondary)
        if (action != null) RowButton(action, of = null, flushStart = true, onClick = onAction)
    }
}
