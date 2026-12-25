@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.spotify

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.spotify.OpenCollection
import com.onyxlens.helix.spotify.SpotifyLibraryFilter
import com.onyxlens.helix.spotify.SpotifyList
import com.onyxlens.helix.spotify.SpotifyNoticeTopic
import com.onyxlens.helix.spotify.SpotifyUiState
import com.onyxlens.helix.spotify.SpotifyViewModel
import com.onyxlens.helix.ui.cockpit.DockTouchTarget
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonSize
import com.onyxlens.helix.ui.theme.HelixButtonVariant
import com.onyxlens.helix.ui.theme.HelixFilterChip
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import com.onyxlens.helix.ui.workspace.LoadingRows
import com.onyxlens.helix.ui.workspace.RowIcon

@Composable
internal fun LibraryTab(state: SpotifyUiState, marks: SongMarks, viewModel: SpotifyViewModel) {
    val collection = state.openCollection
    if (collection != null) {
        CollectionPage(state, collection, marks, viewModel)
        return
    }
    val albums = state.libraryFilter == SpotifyLibraryFilter.ALBUMS
    val browseNotice = state.canRetry && state.noticeTopic == SpotifyNoticeTopic.BROWSE
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FilterChoice("Playlists", !albums) { viewModel.selectLibraryFilter(SpotifyLibraryFilter.PLAYLISTS) }
            FilterChoice("Albums", albums) { viewModel.selectLibraryFilter(SpotifyLibraryFilter.ALBUMS) }
            Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                RowIcon(HelixIcons.Refresh, "Refresh library", !state.isLoading, onClick = viewModel::loadBrowse)
            }
        }
        if (albums) {
            ListOrNote(
                isEmpty = state.savedAlbums.isEmpty(),
                loading = state.isLoading,
                failed = SpotifyList.ALBUMS in state.failedLists,
                texts = ListTexts("No albums in your library", "Your albums could not be loaded."),
                retry = viewModel::loadBrowse.takeIf { !browseNotice },
            ) {
                TileList {
                    items(state.savedAlbums.size, key = { "$it-${state.savedAlbums[it].id}" }) {
                        AlbumRow(state.savedAlbums[it], viewModel)
                    }
                }
            }
        } else {
            ListOrNote(
                isEmpty = state.playlists.isEmpty(),
                loading = state.isLoading,
                failed = SpotifyList.PLAYLISTS in state.failedLists,
                texts = ListTexts("No playlists in your library", "Your playlists could not be loaded."),
                retry = viewModel::loadBrowse.takeIf { !browseNotice },
            ) {
                TileList {
                    items(state.playlists.size, key = { "$it-${state.playlists[it].id}" }) {
                        PlaylistRow(state.playlists[it], viewModel)
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterChoice(label: String, selected: Boolean, onClick: () -> Unit) = HelixFilterChip(
    selected = selected,
    onClick = onClick,
    label = { Text(label, style = MaterialTheme.typography.labelLarge) },
    modifier = Modifier.heightIn(min = DockTouchTarget),
)

@Composable
private fun CollectionPage(
    state: SpotifyUiState,
    collection: OpenCollection,
    marks: SongMarks,
    viewModel: SpotifyViewModel,
) {
    val songs = collection.tracks
    val collectionNotice = state.canRetry && state.noticeTopic == SpotifyNoticeTopic.COLLECTION
    BackHandler(onBack = viewModel::closeCollection)
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RowIcon(HelixIcons.Back, "Back to library", onClick = viewModel::closeCollection)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    collection.title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = HelixText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (songs.isNotEmpty()) {
                    Text(
                        collectionCount(songs.size, collection.trackCount),
                        style = MaterialTheme.typography.bodyMedium,
                        color = HelixTextSecondary,
                    )
                }
            }
            if (songs.isNotEmpty()) {
                HelixButton(
                    label = "Play all",
                    variant = HelixButtonVariant.Secondary,
                    size = HelixButtonSize.Medium,
                    onClick = { viewModel.playCollection(collection) },
                )
            }
        }
        ListOrNote(
            isEmpty = songs.isEmpty(),
            loading = collection.isLoading,
            failed = collection.failed,
            texts = ListTexts("No songs here that Helix can play", "The songs could not be loaded."),
            retry = viewModel::retryOpenCollection.takeIf { !collectionNotice },
        ) {
            TileList {
                songRows(songs, marks, viewModel) { viewModel.playTrack(it, contextUri = collection.contextUri) }
            }
        }
    }
}

@Composable
internal fun LikedTab(state: SpotifyUiState, marks: SongMarks, viewModel: SpotifyViewModel) = ListOrNote(
    isEmpty = state.likedSongs.isEmpty(),
    loading = state.isLoading || state.isLikedLoading,
    failed = SpotifyList.LIKED in state.failedLists,
    texts = ListTexts("No liked songs yet", "Your liked songs could not be loaded."),
    retry = viewModel::refreshLiked.takeIf {
        !(state.canRetry &&
            (state.noticeTopic == SpotifyNoticeTopic.LIKED || state.noticeTopic == SpotifyNoticeTopic.BROWSE))
    },
    refresh = viewModel::refreshLiked,
) {
    TileList { songRows(state.likedSongs, marks, viewModel) }
}

@Composable
internal fun QueueTab(state: SpotifyUiState, marks: SongMarks, viewModel: SpotifyViewModel) = ListOrNote(
    isEmpty = state.queue.isEmpty(),
    loading = state.isQueueLoading || state.isLoading,
    failed = SpotifyList.QUEUE in state.failedLists,
    texts = ListTexts("The queue is empty", "The queue could not be loaded."),
    retry = viewModel::refreshQueue.takeIf {
        !(state.canRetry &&
            (state.noticeTopic == SpotifyNoticeTopic.QUEUE || state.noticeTopic == SpotifyNoticeTopic.BROWSE))
    },
    refresh = viewModel::refreshQueue,
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                "${songCount(state.queue.size)} up next",
                style = MaterialTheme.typography.bodyMedium,
                color = HelixTextSecondary,
                modifier = Modifier.weight(1f),
            )
            RowIcon(HelixIcons.Refresh, "Refresh queue", !state.isQueueLoading, onClick = viewModel::refreshQueue)
        }
        TileList { songRows(state.queue, marks, viewModel, canQueue = false) }
    }
}

private class ListTexts(val empty: String, val failed: String)

/**
 * The list, or why there is none. What was read before stays on screen while it is read again or when that fails.
 * [retry] is null when the line about the failure has a Retry of its own.
 */
@Composable
private fun ListOrNote(
    isEmpty: Boolean,
    loading: Boolean,
    failed: Boolean,
    texts: ListTexts,
    retry: (() -> Unit)?,
    refresh: (() -> Unit)? = null,
    list: @Composable () -> Unit,
) = when {
    !isEmpty -> list()
    loading -> LoadingRows()
    failed -> ListNote(texts.failed, "Retry".takeIf { retry != null }, onAction = { retry?.invoke() })
    else -> ListNote(texts.empty, "Refresh".takeIf { refresh != null }, onAction = { refresh?.invoke() })
}
