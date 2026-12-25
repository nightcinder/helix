@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.spotify

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.spotify.SpotifySearchResults
import com.onyxlens.helix.spotify.SpotifyTab
import com.onyxlens.helix.spotify.SpotifyUiState
import com.onyxlens.helix.spotify.SpotifyViewModel
import com.onyxlens.helix.ui.theme.CornerMedium
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import com.onyxlens.helix.ui.workspace.LoadingRows
import com.onyxlens.helix.ui.workspace.RowIcon

@Composable
internal fun SearchTab(state: SpotifyUiState, marks: SongMarks, viewModel: SpotifyViewModel) {
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SearchField(state.searchQuery, viewModel)
        val results = state.searchResults
        when {
            state.isSearching -> LoadingRows()
            !state.hasSearched -> Unit
            results.isEmpty -> ListNote("Nothing matches ${state.searchedQuery}")
            else -> TileList { results(results, marks, viewModel) }
        }
    }
}

/** The keyboard's search key and the magnifier do the same, so that a click is enough. */
@Composable
private fun SearchField(query: String, viewModel: SpotifyViewModel) {
    OutlinedTextField(
        value = query,
        onValueChange = viewModel::updateSearchQuery,
        placeholder = { Text("Songs, albums, playlists") },
        leadingIcon = {
            RowIcon(HelixIcons.Search, "Search Spotify", query.isNotBlank(), onClick = viewModel::submitSearch)
        },
        trailingIcon = if (query.isEmpty()) {
            null
        } else {
            { RowIcon(HelixIcons.Close, "Clear search") { viewModel.updateSearchQuery("") } }
        },
        singleLine = true,
        shape = RoundedCornerShape(CornerMedium),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { viewModel.submitSearch() }),
        modifier = Modifier.fillMaxWidth(),
    )
}

private fun LazyListScope.results(found: SpotifySearchResults, marks: SongMarks, viewModel: SpotifyViewModel) {
    if (found.tracks.isNotEmpty()) {
        item(key = "songs") { GroupTitle("Songs") }
        songRows(found.tracks, marks, viewModel)
    }
    if (found.albums.isNotEmpty()) {
        item(key = "albums") { GroupTitle("Albums") }
        items(found.albums.size, key = { "album-$it-${found.albums[it].id}" }) {
            AlbumRow(found.albums[it], viewModel) { viewModel.selectTab(SpotifyTab.LIBRARY) }
        }
    }
    if (found.playlists.isNotEmpty()) {
        item(key = "playlists") { GroupTitle("Playlists") }
        items(found.playlists.size, key = { "playlist-$it-${found.playlists[it].id}" }) {
            PlaylistRow(found.playlists[it], viewModel) { viewModel.selectTab(SpotifyTab.LIBRARY) }
        }
    }
}

@Composable
private fun GroupTitle(text: String) =
    Text(text, style = MaterialTheme.typography.labelLarge, color = HelixTextSecondary)
