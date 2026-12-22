package com.onyxlens.helix.ui.spotify

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.net.toUri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onyxlens.helix.spotify.AndroidLocalSessionSource
import com.onyxlens.helix.spotify.LocalPlayerState
import com.onyxlens.helix.spotify.OpenCollection
import com.onyxlens.helix.spotify.SpotifyAlbum
import com.onyxlens.helix.spotify.SpotifyAuthService
import com.onyxlens.helix.spotify.SpotifyAuthState
import com.onyxlens.helix.spotify.SpotifyDisplayNowPlaying
import com.onyxlens.helix.spotify.SpotifyLibraryFilter
import com.onyxlens.helix.spotify.SpotifyPlaylist
import com.onyxlens.helix.spotify.SpotifyTab
import com.onyxlens.helix.spotify.SpotifyTrack
import com.onyxlens.helix.spotify.SpotifyUiState
import com.onyxlens.helix.spotify.SpotifyViewModel
import com.onyxlens.helix.spotify.formatSpotifyDuration
import com.onyxlens.helix.spotify.resolveNowPlaying
import com.onyxlens.helix.ui.theme.CockpitBackground
import com.onyxlens.helix.ui.theme.CornerLarge
import com.onyxlens.helix.ui.theme.CornerMedium
import com.onyxlens.helix.ui.theme.CornerSmall
import com.onyxlens.helix.ui.theme.CyanPrimary
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonSize
import com.onyxlens.helix.ui.theme.HelixButtonVariant
import com.onyxlens.helix.ui.theme.HelixFilterChip
import com.onyxlens.helix.ui.theme.OnCyanPrimary
import com.onyxlens.helix.ui.state.TrackRecomposition
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import com.onyxlens.helix.ui.theme.pressScale

/** Provided by MainActivity; null when Spotify is unavailable (e.g. detached panel windows). */
val LocalSpotifyViewModel = staticCompositionLocalOf<SpotifyViewModel?> { null }

private val PanelBackground = CockpitBackground
private val TouchMin = 48.dp
private val TouchPrimary = 56.dp

private val TelemetryMonoStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontWeight = FontWeight.Medium,
    fontSize = 14.sp,
    lineHeight = 20.sp,
    fontFeatureSettings = "tnum",
)

/**
 * Music-only Spotify panel for local headset playback (no Connect control of other devices).
 * Opaque `#0A0F14` ground so it never punches through optical see-through in Full Space.
 */
@Composable
fun SpotifyPanel(
    viewModel: SpotifyViewModel,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TrackRecomposition("SpotifyPanel")
    val state by viewModel.uiState.collectSliceWithLifecycle { it.withoutPlaybackState() }
    DisposableEffect(viewModel) {
        viewModel.start()
        onDispose { viewModel.stop() }
    }
    val context = LocalContext.current
    val currentClose by rememberUpdatedState(onClose)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(PanelBackground)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = "Spotify",
                fontSize = 20.sp,
                lineHeight = 28.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (state.isSignedIn) {
                HelixButton(
                    label = "Sign out",
                    variant = HelixButtonVariant.Tertiary,
                    size = HelixButtonSize.Medium,
                    onClick = viewModel::signOut,
                )
            }
            SpotifyIconAction(
                icon = Icons.Default.Close,
                contentDescription = "Close Spotify",
                onClick = { currentClose() },
            )
        }

        state.message?.let { msg ->
            MessageBanner(message = msg, onDismiss = viewModel::dismissMessage)
        }

        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(CornerLarge),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SpotifyPanelNowPlayingCard(
                    viewModel = viewModel,
                    onOpenNotificationSettings = { openNotificationAccessSettings(context) },
                    onOpenSpotify = { openSpotifyApp(context) },
                )
            }
        }

        when {
            state.auth == SpotifyAuthState.NotConfigured ->
                NotConfiguredCard(state = state, onSetOverride = viewModel::setClientIdOverride)
            !state.isSignedIn ->
                SignInSection(
                    auth = state.auth,
                    onSignIn = { viewModel.signIn { url -> openBrowser(context, url) } },
                )
            else ->
                SpotifyBrowseContent(
                    state = state,
                    viewModel = viewModel,
                    showBanner = false,
                    showInlineTransport = false,
                )
        }
    }
}

/**
 * Signed-in Spotify music slot inside `MediaSlot.kt` (`MusicSlot`).
 * Renders transport, `SliderState` seek bar, likes, and Library / Liked / Search / Queue tabs.
 */
@Composable
fun ColumnScope.SpotifyBrowse(viewModel: SpotifyViewModel) {
    val state by viewModel.uiState.collectSliceWithLifecycle { it.withoutPlaybackState() }
    SpotifyBrowseContent(
        state = state,
        viewModel = viewModel,
        showBanner = true,
        showInlineTransport = true,
    )
}

@Composable
fun ColumnScope.SpotifyBrowse(state: SpotifyUiState, viewModel: SpotifyViewModel) {
    SpotifyBrowseContent(
        state = state.withoutPlaybackState(),
        viewModel = viewModel,
        showBanner = true,
        showInlineTransport = true,
    )
}

@Composable
private fun ColumnScope.SpotifyBrowseContent(
    state: SpotifyUiState,
    viewModel: SpotifyViewModel,
    showBanner: Boolean,
    showInlineTransport: Boolean,
) {
    val context = LocalContext.current
    if (!state.isSignedIn) {
        SignInSection(
            auth = state.auth,
            onSignIn = { viewModel.signIn { url -> openBrowser(context, url) } },
        )
        return
    }

    if (showBanner) {
        state.message?.let { msg ->
            MessageBanner(message = msg, onDismiss = viewModel::dismissMessage)
            Spacer(modifier = Modifier.size(8.dp))
        }
    }

    if (showInlineTransport) {
        SpotifyInlineTransportCard(
            viewModel = viewModel,
            onOpenSpotify = { openSpotifyApp(context) },
        )
    }

    val tabs = SpotifyTab.entries
    val selectedIndex = tabs.indexOf(state.selectedTab).coerceAtLeast(0)
    SecondaryTabRow(
        selectedTabIndex = selectedIndex,
        containerColor = PanelBackground,
        contentColor = MaterialTheme.colorScheme.onSurface,
        divider = { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant) },
    ) {
        tabs.forEach { tab ->
            val selected = state.selectedTab == tab
            val interaction = remember { MutableInteractionSource() }
            Tab(
                selected = selected,
                onClick = { viewModel.selectTab(tab) },
                interactionSource = interaction,
                selectedContentColor = MaterialTheme.colorScheme.onSurface,
                unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .defaultMinSize(minHeight = TouchMin)
                    .pressScale(interaction),
                text = {
                    Text(
                        text = tabLabel(tab),
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }
    }

    Spacer(modifier = Modifier.size(8.dp))

    Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
        when (state.selectedTab) {
            SpotifyTab.LIBRARY -> LibraryTabContent(state = state, viewModel = viewModel)
            SpotifyTab.LIKES -> LikesTabContent(state = state, viewModel = viewModel)
            SpotifyTab.SEARCH -> SearchTabContent(state = state, viewModel = viewModel)
            SpotifyTab.QUEUE -> QueueTabContent(state = state, viewModel = viewModel)
        }
    }
}

private fun tabLabel(tab: SpotifyTab): String = when (tab) {
    SpotifyTab.LIBRARY -> "Library"
    SpotifyTab.LIKES -> "Liked"
    SpotifyTab.SEARCH -> "Search"
    SpotifyTab.QUEUE -> "Queue"
}

@Composable
private fun NowPlayingHeader(nowPlaying: SpotifyDisplayNowPlaying) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        val art = nowPlaying.artwork
        if (art != null) {
            Image(
                bitmap = art.asImageBitmap(),
                contentDescription = "Album artwork",
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(CornerSmall)),
            )
        } else {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(CornerSmall))
                    .background(MaterialTheme.colorScheme.surfaceBright),
            ) {
                Icon(
                    imageVector = Icons.Default.MusicNote,
                    contentDescription = null,
                    tint = CyanPrimary,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = nowPlaying.title.ifBlank { "Nothing playing" },
                fontSize = 16.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitle = listOf(nowPlaying.artist, nowPlaying.album)
                .filter { it.isNotBlank() }
                .joinToString(" · ")
            if (subtitle.isNotEmpty()) {
                Text(
                    text = subtitle,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun SpotifyPanelNowPlayingCard(
    viewModel: SpotifyViewModel,
    onOpenNotificationSettings: () -> Unit,
    onOpenSpotify: () -> Unit,
) {
    val slice by viewModel.uiState.collectSliceWithLifecycle {
        val np = resolveNowPlaying(it.local, it.nowPlaying, it.likedTrackUris)?.copy(positionMs = 0L)
        Triple(np, it.pendingLikeUris, if (np == null) it.local else LocalPlayerState.NeedsNotificationAccess)
    }
    val nowPlaying = slice.first
    val pendingLikes = slice.second
    if (nowPlaying != null) {
        NowPlayingHeader(nowPlaying = nowPlaying)
        NowPlayingControls(
            viewModel = viewModel,
            nowPlaying = nowPlaying,
            pendingLikes = pendingLikes,
            onTogglePlayPause = viewModel::togglePlayPause,
            onPrevious = viewModel::skipPrevious,
            onNext = viewModel::skipNext,
            onSeek = viewModel::seekTo,
            onToggleLike = viewModel::toggleLike,
        )
    } else {
        LocalIdleRow(
            local = slice.third,
            onOpenNotificationSettings = onOpenNotificationSettings,
            onOpenSpotify = onOpenSpotify,
        )
    }
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun SpotifyInlineTransportCard(
    viewModel: SpotifyViewModel,
    onOpenSpotify: () -> Unit,
) {
    val slice by viewModel.uiState.collectSliceWithLifecycle {
        val np = resolveNowPlaying(it.local, it.nowPlaying, it.likedTrackUris)?.copy(positionMs = 0L)
        Triple(np, it.pendingLikeUris, it.local to (it.local is LocalPlayerState.Active))
    }
    val nowPlaying = slice.first
    val pendingLikes = slice.second
    val local = slice.third.first
    val isLocalActive = slice.third.second
    if (nowPlaying != null) {
        // MusicSlot already renders title/artist above when LocalPlayerState.Active; show header only for Web fallback.
        if (!isLocalActive) {
            NowPlayingHeader(nowPlaying = nowPlaying)
            Spacer(modifier = Modifier.size(8.dp))
        }
        NowPlayingControls(
            viewModel = viewModel,
            nowPlaying = nowPlaying,
            pendingLikes = pendingLikes,
            onTogglePlayPause = viewModel::togglePlayPause,
            onPrevious = viewModel::skipPrevious,
            onNext = viewModel::skipNext,
            onSeek = viewModel::seekTo,
            onToggleLike = viewModel::toggleLike,
        )
        Spacer(modifier = Modifier.size(8.dp))
    } else if (local is LocalPlayerState.LocalPlayerUnavailable && local.installed) {
        StatusRow(
            text = "Start playback in Spotify on this device.",
            action = "Open Spotify",
            onAction = onOpenSpotify,
        )
        Spacer(modifier = Modifier.size(8.dp))
    }
}

@Composable
private fun NowPlayingControls(
    viewModel: SpotifyViewModel,
    nowPlaying: SpotifyDisplayNowPlaying,
    pendingLikes: Set<String>,
    onTogglePlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleLike: (SpotifyTrack) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
        if (nowPlaying.durationMs > 0L) {
            NowPlayingProgressRow(
                viewModel = viewModel,
                durationMs = nowPlaying.durationMs,
                onSeek = onSeek,
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            SpotifyIconAction(
                icon = Icons.Default.SkipPrevious,
                contentDescription = "Previous track",
                onClick = onPrevious,
            )
            PrimaryPlayPauseButton(
                isPlaying = nowPlaying.isPlaying,
                onClick = onTogglePlayPause,
            )
            SpotifyIconAction(
                icon = Icons.Default.SkipNext,
                contentDescription = "Next track",
                onClick = onNext,
            )
            Spacer(modifier = Modifier.weight(1f))
            val likeTrack = nowPlaying.trackForLike
            if (likeTrack != null) {
                LikeToggleButton(
                    isLiked = nowPlaying.isLiked,
                    enabled = likeTrack.uri !in pendingLikes,
                    onClick = { onToggleLike(likeTrack) },
                )
            }
        }
    }
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun NowPlayingProgressRow(
    viewModel: SpotifyViewModel,
    durationMs: Long,
    onSeek: (Long) -> Unit,
) {
    TrackRecomposition("NowPlayingProgressRow")
    val positionMs by viewModel.uiState.collectSliceWithLifecycle { state ->
        resolveNowPlaying(state.local, state.nowPlaying, state.likedTrackUris)?.positionMs ?: 0L
    }
    val fraction = (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    val sliderState = rememberSliderState(fraction)
    LaunchedEffect(fraction, sliderState.isDragging) {
        if (!sliderState.isDragging) {
            sliderState.value = fraction
        }
    }
    val displayedMs = if (sliderState.isDragging) {
        (sliderState.value * durationMs).toLong()
    } else {
        positionMs
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = formatSpotifyDuration(displayedMs),
            style = TelemetryMonoStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Slider(
            state = sliderState,
            onValueChange = { sliderState.value = it },
            onValueChangeFinished = {
                onSeek((sliderState.value * durationMs).toLong())
            },
            colors = SliderDefaults.colors(
                thumbColor = CyanPrimary,
                activeTrackColor = CyanPrimary,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceBright,
            ),
            modifier = Modifier.weight(1f),
        )
        Text(
            text = formatSpotifyDuration(durationMs),
            style = TelemetryMonoStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PrimaryPlayPauseButton(isPlaying: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    IconButton(
        onClick = onClick,
        interactionSource = interaction,
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = CyanPrimary,
            contentColor = OnCyanPrimary,
        ),
        modifier = Modifier
            .size(TouchPrimary)
            .clip(RoundedCornerShape(CornerLarge))
            .pressScale(interaction),
    ) {
        Icon(
            imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
            contentDescription = if (isPlaying) "Pause" else "Play",
            modifier = Modifier.size(24.dp),
        )
    }
}

@Composable
private fun LibraryTabContent(state: SpotifyUiState, viewModel: SpotifyViewModel) {
    val collection = state.openCollection
    if (collection != null) {
        CollectionDetailView(
            collection = collection,
            likedUris = state.likedTrackUris,
            pendingLikes = state.pendingLikeUris,
            onBack = viewModel::closeCollection,
            onPlayAll = { viewModel.playCollection(collection) },
            onPlayTrack = { track -> viewModel.playTrack(track, contextUri = collection.contextUri) },
            onQueueTrack = viewModel::addToQueue,
            onToggleLike = viewModel::toggleLike,
        )
        return
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            HelixFilterChip(
                selected = state.libraryFilter == SpotifyLibraryFilter.PLAYLISTS,
                onClick = { viewModel.selectLibraryFilter(SpotifyLibraryFilter.PLAYLISTS) },
                label = { Text("Playlists") },
            )
            HelixFilterChip(
                selected = state.libraryFilter == SpotifyLibraryFilter.ALBUMS,
                onClick = { viewModel.selectLibraryFilter(SpotifyLibraryFilter.ALBUMS) },
                label = { Text("Albums") },
            )
            Spacer(modifier = Modifier.weight(1f))
            SpotifyIconAction(
                icon = Icons.Default.Refresh,
                contentDescription = "Refresh library",
                onClick = viewModel::loadBrowse,
            )
        }

        if (state.isLoading && state.playlists.isEmpty() && state.savedAlbums.isEmpty()) {
            LoadingRow(label = "Loading library…")
            return@Column
        }

        when (state.libraryFilter) {
            SpotifyLibraryFilter.PLAYLISTS -> {
                if (state.playlists.isEmpty()) {
                    EmptyStateRow(
                        message = "No playlists in your library",
                        actionLabel = "Refresh",
                        pending = state.isLoading,
                        onAction = viewModel::loadBrowse,
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(state.playlists, key = { it.id }) { playlist ->
                            PlaylistRow(
                                playlist = playlist,
                                onOpen = { viewModel.openPlaylist(playlist) },
                                onPlay = { viewModel.playPlaylist(playlist) },
                            )
                        }
                    }
                }
            }
            SpotifyLibraryFilter.ALBUMS -> {
                if (state.savedAlbums.isEmpty()) {
                    EmptyStateRow(
                        message = "No saved albums in your library",
                        actionLabel = "Refresh",
                        pending = state.isLoading,
                        onAction = viewModel::loadBrowse,
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(state.savedAlbums, key = { it.id }) { album ->
                            AlbumRow(
                                album = album,
                                onOpen = { viewModel.openAlbum(album) },
                                onPlay = { viewModel.playAlbum(album) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CollectionDetailView(
    collection: OpenCollection,
    likedUris: Set<String>,
    pendingLikes: Set<String>,
    onBack: () -> Unit,
    onPlayAll: () -> Unit,
    onPlayTrack: (SpotifyTrack) -> Unit,
    onQueueTrack: (SpotifyTrack) -> Unit,
    onToggleLike: (SpotifyTrack) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            SpotifyIconAction(
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Back to library",
                onClick = onBack,
            )
            Text(
                text = collection.title,
                fontSize = 16.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (collection.tracks.isNotEmpty()) {
                HelixButton(
                    label = "Play all",
                    icon = Icons.Default.PlayArrow,
                    variant = HelixButtonVariant.Secondary,
                    size = HelixButtonSize.Medium,
                    onClick = onPlayAll,
                )
            }
        }
        when {
            collection.isLoading -> LoadingRow(label = "Loading tracks…")
            collection.tracks.isEmpty() -> EmptyStateRow(
                message = "No music tracks in this collection",
                actionLabel = "Back",
                onAction = onBack,
            )
            else -> LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // A playlist may hold the same song more than once, so the URI alone is not a unique key.
                itemsIndexed(collection.tracks, key = { idx, t -> "$idx-${t.uri}" }) { _, track ->
                    TrackRow(
                        track = track,
                        isLiked = track.uri in likedUris,
                        likeEnabled = track.uri !in pendingLikes,
                        onPlay = { onPlayTrack(track) },
                        onQueue = { onQueueTrack(track) },
                        onToggleLike = { onToggleLike(track) },
                    )
                }
            }
        }
    }
}

@Composable
private fun LikesTabContent(state: SpotifyUiState, viewModel: SpotifyViewModel) {
    if (state.isLoading && state.likedSongs.isEmpty()) {
        LoadingRow(label = "Loading liked songs…")
        return
    }
    if (state.likedSongs.isEmpty()) {
        EmptyStateRow(
            message = "No liked songs yet",
            actionLabel = "Refresh",
            pending = state.isLoading,
            onAction = viewModel::loadBrowse,
        )
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(state.likedSongs, key = { it.uri }) { track ->
            TrackRow(
                track = track,
                isLiked = track.uri in state.likedTrackUris,
                likeEnabled = track.uri !in state.pendingLikeUris,
                onPlay = { viewModel.playTrack(track) },
                onQueue = { viewModel.addToQueue(track) },
                onToggleLike = { viewModel.toggleLike(track) },
            )
        }
    }
}

@Composable
private fun SearchTabContent(state: SpotifyUiState, viewModel: SpotifyViewModel) {
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = viewModel::updateSearchQuery,
                placeholder = { Text("Songs, albums, playlists") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = if (state.searchQuery.isNotEmpty()) {
                    {
                        IconButton(onClick = { viewModel.updateSearchQuery("") }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear search")
                        }
                    }
                } else {
                    null
                },
                singleLine = true,
                shape = RoundedCornerShape(CornerSmall),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { viewModel.submitSearch() }),
                modifier = Modifier.weight(1f),
            )
            HelixButton(
                label = "Search",
                variant = HelixButtonVariant.Secondary,
                size = HelixButtonSize.Medium,
                enabled = state.searchQuery.isNotBlank(),
                pending = state.isSearching,
                onClick = viewModel::submitSearch,
            )
        }

        when {
            state.isSearching -> LoadingRow(label = "Searching Spotify…")
            !state.hasSearched -> Text(
                text = "Search Spotify for songs, albums, or playlists.",
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            state.searchResults.isEmpty -> Text(
                text = "No music matched your search.",
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else -> LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.searchResults.tracks.isNotEmpty()) {
                    item(key = "header-tracks") { GroupHeader("Songs") }
                    items(state.searchResults.tracks, key = { "t-${it.uri}" }) { track ->
                        TrackRow(
                            track = track,
                            isLiked = track.uri in state.likedTrackUris,
                            likeEnabled = track.uri !in state.pendingLikeUris,
                            onPlay = { viewModel.playTrack(track) },
                            onQueue = { viewModel.addToQueue(track) },
                            onToggleLike = { viewModel.toggleLike(track) },
                        )
                    }
                }
                if (state.searchResults.albums.isNotEmpty()) {
                    item(key = "header-albums") { GroupHeader("Albums") }
                    items(state.searchResults.albums, key = { "a-${it.id}" }) { album ->
                        AlbumRow(
                            album = album,
                            onOpen = {
                                viewModel.selectTab(SpotifyTab.LIBRARY)
                                viewModel.openAlbum(album)
                            },
                            onPlay = { viewModel.playAlbum(album) },
                        )
                    }
                }
                if (state.searchResults.playlists.isNotEmpty()) {
                    item(key = "header-playlists") { GroupHeader("Playlists") }
                    items(state.searchResults.playlists, key = { "p-${it.id}" }) { playlist ->
                        PlaylistRow(
                            playlist = playlist,
                            onOpen = {
                                viewModel.selectTab(SpotifyTab.LIBRARY)
                                viewModel.openPlaylist(playlist)
                            },
                            onPlay = { viewModel.playPlaylist(playlist) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QueueTabContent(state: SpotifyUiState, viewModel: SpotifyViewModel) {
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.isQueueLoading && state.queue.isEmpty()) {
            LoadingRow(label = "Loading queue…")
            return@Column
        }
        if (state.queue.isEmpty()) {
            EmptyStateRow(
                message = "Playback queue is empty",
                actionLabel = "Refresh",
                pending = state.isQueueLoading,
                onAction = viewModel::refreshQueue,
            )
            return@Column
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = "${state.queue.size} up next",
                fontSize = 14.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            SpotifyIconAction(
                icon = Icons.Default.Refresh,
                contentDescription = "Refresh queue",
                onClick = viewModel::refreshQueue,
            )
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(state.queue, key = { idx, t -> "$idx-${t.uri}" }) { _, track ->
                TrackRow(
                    track = track,
                    isLiked = track.uri in state.likedTrackUris,
                    likeEnabled = track.uri !in state.pendingLikeUris,
                    onPlay = { viewModel.playTrack(track) },
                    onQueue = null,
                    onToggleLike = { viewModel.toggleLike(track) },
                )
            }
        }
    }
}

@Composable
private fun GroupHeader(title: String) {
    Text(
        text = title,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun PlaylistRow(
    playlist: SpotifyPlaylist,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
) {
    val meta = buildList {
        if (playlist.owner.isNotBlank()) add(playlist.owner)
        playlist.trackCount?.let { add("$it songs") }
    }.joinToString(" · ")
    CollectionRow(
        icon = Icons.Default.MusicNote,
        title = playlist.name,
        meta = meta,
        onOpen = onOpen,
        onPlay = onPlay,
    )
}

@Composable
private fun AlbumRow(
    album: SpotifyAlbum,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
) {
    val meta = buildList {
        if (album.artists.isNotBlank()) add(album.artists)
        album.trackCount?.let { add("$it songs") }
    }.joinToString(" · ")
    CollectionRow(
        icon = Icons.Default.Album,
        title = album.name,
        meta = meta,
        onOpen = onOpen,
        onPlay = onPlay,
    )
}

@Composable
private fun CollectionRow(
    icon: ImageVector,
    title: String,
    meta: String,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = TouchMin)
            .clip(RoundedCornerShape(CornerMedium))
            .background(MaterialTheme.colorScheme.surface)
            .clickable(
                interactionSource = interaction,
                indication = androidx.compose.foundation.LocalIndication.current,
                onClick = onOpen,
            )
            .pressScale(interaction)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = CyanPrimary,
            modifier = Modifier.size(20.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 16.sp,
                lineHeight = 24.sp,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (meta.isNotEmpty()) {
                Text(
                    text = meta,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        SpotifyIconAction(
            icon = Icons.Default.PlayArrow,
            contentDescription = "Play $title",
            onClick = onPlay,
        )
    }
}

@Composable
private fun TrackRow(
    track: SpotifyTrack,
    isLiked: Boolean,
    likeEnabled: Boolean,
    onPlay: () -> Unit,
    onQueue: (() -> Unit)?,
    onToggleLike: () -> Unit,
) {
    val subtitle = buildList {
        if (track.artists.isNotBlank()) add(track.artists)
        if (track.album.isNotBlank()) add(track.album)
    }.joinToString(" · ")
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = TouchMin)
            .clip(RoundedCornerShape(CornerMedium))
            .background(MaterialTheme.colorScheme.surface)
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.name,
                fontSize = 16.sp,
                lineHeight = 24.sp,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotEmpty()) {
                Text(
                    text = subtitle,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (track.durationMs > 0L) {
            Text(
                text = formatSpotifyDuration(track.durationMs),
                style = TelemetryMonoStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LikeToggleButton(
            isLiked = isLiked,
            enabled = likeEnabled,
            onClick = onToggleLike,
        )
        if (onQueue != null) {
            SpotifyIconAction(
                icon = Icons.Default.Add,
                contentDescription = "Add ${track.name} to queue",
                onClick = onQueue,
            )
        }
        SpotifyIconAction(
            icon = Icons.Default.PlayArrow,
            contentDescription = "Play ${track.name}",
            onClick = onPlay,
        )
    }
}

@Composable
private fun LikeToggleButton(isLiked: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    IconButton(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interaction,
        modifier = Modifier
            .size(TouchMin)
            .pressScale(interaction),
    ) {
        Icon(
            imageVector = if (isLiked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
            contentDescription = if (isLiked) "Remove from liked songs" else "Save to liked songs",
            tint = if (isLiked) CyanPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun SpotifyIconAction(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    size: Dp = TouchMin,
) {
    val interaction = remember { MutableInteractionSource() }
    IconButton(
        onClick = onClick,
        interactionSource = interaction,
        modifier = Modifier
            .size(size)
            .pressScale(interaction),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun LocalIdleRow(
    local: LocalPlayerState,
    onOpenNotificationSettings: () -> Unit,
    onOpenSpotify: () -> Unit,
) {
    when (local) {
        LocalPlayerState.NeedsNotificationAccess -> StatusRow(
            text = "Allow notification access so Helix can control Spotify on this device.",
            action = "Allow access",
            onAction = onOpenNotificationSettings,
        )
        is LocalPlayerState.LocalPlayerUnavailable -> {
            if (local.installed) {
                StatusRow(
                    text = "Nothing playing on this device.",
                    action = "Open Spotify",
                    onAction = onOpenSpotify,
                )
            } else {
                Text(
                    text = "Spotify is not installed on this device.",
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        is LocalPlayerState.Active -> Text(
            text = "Nothing playing on this device.",
            fontSize = 14.sp,
            lineHeight = 20.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SignInSection(auth: SpotifyAuthState, onSignIn: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        HelixButton(
            label = if (auth == SpotifyAuthState.Authorizing) "Waiting for browser…" else "Connect Spotify",
            variant = HelixButtonVariant.Primary,
            pending = auth == SpotifyAuthState.Authorizing,
            onClick = onSignIn,
        )
        (auth as? SpotifyAuthState.Failed)?.let {
            Text(
                text = it.message,
                color = MaterialTheme.colorScheme.error,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )
        }
    }
}

@Composable
private fun MessageBanner(message: String, onDismiss: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(CornerMedium))
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            text = message,
            color = MaterialTheme.colorScheme.error,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            modifier = Modifier.weight(1f),
        )
        HelixButton(
            label = "Dismiss",
            variant = HelixButtonVariant.Tertiary,
            size = HelixButtonSize.Medium,
            onClick = onDismiss,
        )
    }
}

@Composable
private fun LoadingRow(label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.padding(vertical = 12.dp),
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(20.dp),
            strokeWidth = 2.dp,
            color = CyanPrimary,
        )
        Text(
            text = label,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun EmptyStateRow(
    message: String,
    actionLabel: String,
    pending: Boolean = false,
    onAction: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = message,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        HelixButton(
            label = actionLabel,
            variant = HelixButtonVariant.Secondary,
            size = HelixButtonSize.Medium,
            pending = pending,
            onClick = onAction,
        )
    }
}

@Composable
private fun StatusRow(text: String, action: String, onAction: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = text,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        HelixButton(
            label = action,
            variant = HelixButtonVariant.Secondary,
            size = HelixButtonSize.Medium,
            onClick = onAction,
        )
    }
}

@Composable
internal fun NotConfiguredCard(state: SpotifyUiState, onSetOverride: (String) -> Unit) {
    var input by rememberSaveable { mutableStateOf(state.clientIdOverride.orEmpty()) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        Text(
            text = SpotifyAuthService.NOT_CONFIGURED,
            fontSize = 16.sp,
            lineHeight = 24.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.error,
        )
        Text(
            text = "Set HELIX_SPOTIFY_CLIENT_ID at build time, or enter your Spotify app's public client id (no secret needed).",
            fontSize = 14.sp,
            lineHeight = 20.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            label = { Text("Spotify client id") },
            singleLine = true,
            shape = RoundedCornerShape(CornerSmall),
            modifier = Modifier.fillMaxWidth(),
        )
        HelixButton(
            label = "Save client id",
            variant = HelixButtonVariant.Primary,
            onClick = { onSetOverride(input) },
        )
    }
}

/**
 * Everything Spotify needs configured, in one place for Settings: notification access, client id, Connect /
 * sign out.
 */
@Composable
fun SpotifySetupSection(viewModel: SpotifyViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        state.message?.let { msg ->
            MessageBanner(message = msg, onDismiss = viewModel::dismissMessage)
        }
        when (val local = state.local) {
            LocalPlayerState.NeedsNotificationAccess -> StatusRow(
                text = "Allow notification access so Helix can control Spotify on this device.",
                action = "Open settings",
                onAction = { openNotificationAccessSettings(context) },
            )
            is LocalPlayerState.LocalPlayerUnavailable -> StatusRow(
                text = if (local.installed) {
                    "Notification access granted. Start playback in Spotify."
                } else {
                    "Spotify is not installed on this device."
                },
                action = "Notification access",
                onAction = { openNotificationAccessSettings(context) },
            )
            is LocalPlayerState.Active -> Text(
                text = "Spotify session connected on this device.",
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        when {
            state.auth == SpotifyAuthState.NotConfigured ->
                NotConfiguredCard(state = state, onSetOverride = viewModel::setClientIdOverride)
            state.isSignedIn ->
                HelixButton(
                    label = "Sign out of Spotify",
                    variant = HelixButtonVariant.Secondary,
                    size = HelixButtonSize.Medium,
                    onClick = viewModel::signOut,
                )
            else ->
                SignInSection(
                    auth = state.auth,
                    onSignIn = { viewModel.signIn { url -> openBrowser(context, url) } },
                )
        }
    }
}

internal fun openNotificationAccessSettings(context: Context) {
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

internal fun openBrowser(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

internal fun openSpotifyApp(context: Context) {
    runCatching {
        val launch = context.packageManager.getLaunchIntentForPackage(AndroidLocalSessionSource.SPOTIFY_PACKAGE)
            ?: Intent(Intent.ACTION_VIEW, "spotify:".toUri()).setPackage(AndroidLocalSessionSource.SPOTIFY_PACKAGE)
        context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
