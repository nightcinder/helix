package com.onyxlens.helix.spotify

import android.graphics.Bitmap
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class SpotifyTab { LIBRARY, LIKES, SEARCH, QUEUE }

enum class SpotifyLibraryFilter { PLAYLISTS, ALBUMS }

@Immutable
data class OpenCollection(
    val title: String,
    val contextUri: String,
    val tracks: List<SpotifyTrack> = emptyList(),
    val isLoading: Boolean = false,
)

@Immutable
data class SpotifyDisplayNowPlaying(
    val title: String,
    val artist: String,
    val album: String,
    val artwork: Bitmap?,
    val isPlaying: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val trackUri: String?,
    val isLiked: Boolean,
    val trackForLike: SpotifyTrack?,
)

/**
 * Merges local headset `MediaSession` state with Web API `currently-playing`. Local headset playback wins whenever active
 * so transport and progress reflect the headset's Spotify session immediately; Web API supplies track URI / metadata when
 * notification access is missing or `MediaMetadata` omits the Spotify track URI.
 */
fun resolveNowPlaying(
    local: LocalPlayerState,
    web: SpotifyNowPlaying?,
    likedTrackUris: Set<String>,
): SpotifyDisplayNowPlaying? {
    if (local is LocalPlayerState.Active) {
        val snap = local.snapshot
        if (snap.title.isNotBlank() || snap.durationMs > 0L) {
            val matchingWebTrack = web?.track?.takeIf {
                it.uri == snap.mediaId || it.name.equals(snap.title, ignoreCase = true)
            }
            val uri = snap.mediaId.takeIf { it.startsWith("spotify:track:") } ?: matchingWebTrack?.uri
            return SpotifyDisplayNowPlaying(
                title = snap.title.ifBlank { matchingWebTrack?.name.orEmpty() },
                artist = snap.artist.ifBlank { matchingWebTrack?.artists.orEmpty() },
                album = snap.album.ifBlank { matchingWebTrack?.album.orEmpty() },
                artwork = snap.artwork,
                isPlaying = snap.isPlaying,
                positionMs = snap.positionMs.coerceAtLeast(0L),
                durationMs = snap.durationMs.takeIf { it > 0L } ?: (matchingWebTrack?.durationMs ?: 0L),
                trackUri = uri,
                isLiked = uri != null && uri in likedTrackUris,
                trackForLike = matchingWebTrack ?: uri?.let {
                    SpotifyTrack(
                        id = it.removePrefix("spotify:track:"),
                        name = snap.title,
                        artists = snap.artist,
                        uri = it,
                        album = snap.album,
                        durationMs = snap.durationMs,
                    )
                },
            )
        }
    }
    val track = web?.track ?: return null
    return SpotifyDisplayNowPlaying(
        title = track.name,
        artist = track.artists,
        album = track.album,
        artwork = null,
        isPlaying = web.isPlaying,
        positionMs = web.progressMs.coerceAtLeast(0L),
        durationMs = web.durationMs.takeIf { it > 0L } ?: track.durationMs,
        trackUri = track.uri,
        isLiked = track.uri in likedTrackUris,
        trackForLike = track,
    )
}

/** Returns true only on the false->true video start transition when auto-pause is enabled. */
fun shouldAutoPauseSpotify(
    wasVideoActive: Boolean,
    isVideoActive: Boolean,
    pauseOnVideoStart: Boolean,
): Boolean = !wasVideoActive && isVideoActive && pauseOnVideoStart

/** Formats track position/duration in `m:ss` (or `h:mm:ss` >= 1 hour) for tabular-numeral transport readouts. */
fun formatSpotifyDuration(ms: Long): String {
    val totalSeconds = (ms.coerceAtLeast(0L)) / 1_000L
    val hours = totalSeconds / 3_600L
    val minutes = (totalSeconds % 3_600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}

@Immutable
data class SpotifyUiState(
    val auth: SpotifyAuthState = SpotifyAuthState.SignedOut,
    val local: LocalPlayerState = LocalPlayerState.NeedsNotificationAccess,
    val nowPlaying: SpotifyNowPlaying? = null,
    val selectedTab: SpotifyTab = SpotifyTab.LIBRARY,
    val libraryFilter: SpotifyLibraryFilter = SpotifyLibraryFilter.PLAYLISTS,
    val playlists: List<SpotifyPlaylist> = emptyList(),
    val savedAlbums: List<SpotifyAlbum> = emptyList(),
    val openCollection: OpenCollection? = null,
    val likedSongs: List<SpotifyTrack> = emptyList(),
    val likedTrackUris: Set<String> = emptySet(),
    val searchQuery: String = "",
    val searchResults: SpotifySearchResults = SpotifySearchResults(),
    val isSearching: Boolean = false,
    val hasSearched: Boolean = false,
    val queue: List<SpotifyTrack> = emptyList(),
    val isLoading: Boolean = false,
    val isQueueLoading: Boolean = false,
    val pendingLikeUris: Set<String> = emptySet(),
    val pauseOnVideoStart: Boolean = DataStoreSpotifyPreferencesStore.DEFAULT_PAUSE_ON_VIDEO_START,
    val message: String? = null,
    val clientIdOverride: String? = null,
) {
    val isConfigured: Boolean get() = auth != SpotifyAuthState.NotConfigured
    val isSignedIn: Boolean get() = auth == SpotifyAuthState.SignedIn

    /** Drops high-frequency local/web playback state so browse tabs do not recompose on 1 s ticks. */
    fun withoutPlaybackState(): SpotifyUiState = copy(
        local = LocalPlayerState.NeedsNotificationAccess,
        nowPlaying = null,
    )
}

@Stable
class SpotifyViewModel(
    private val auth: SpotifyAuthService,
    private val api: SpotifyWebApi,
    private val localPlayer: LocalSpotifyPlayer,
    private val config: SpotifyClientConfig,
    private val prefsStore: SpotifyPreferencesStore? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        SpotifyUiState(auth = auth.state.value, local = localPlayer.state.value),
    )
    val uiState: StateFlow<SpotifyUiState> = _uiState.asStateFlow()
    private var pollJob: Job? = null
    private var collectionJob: Job? = null
    private val checkedSavedUris = mutableSetOf<String>()
    private val pausePrefLock = Any()
    private var hasUserToggledPausePref = false

    init {
        viewModelScope.launch {
            auth.state.collect { s ->
                _uiState.update { it.copy(auth = s) }
                if (s == SpotifyAuthState.SignedIn) {
                    loadBrowse()
                } else if (s == SpotifyAuthState.SignedOut || s == SpotifyAuthState.NotConfigured) {
                    checkedSavedUris.clear()
                    _uiState.update { clearSignedInContent(it) }
                }
            }
        }
        viewModelScope.launch {
            localPlayer.state.collect { s -> _uiState.update { it.copy(local = s) } }
        }
        viewModelScope.launch {
            auth.refreshState()
            _uiState.update { it.copy(clientIdOverride = config.overrideClientId()) }
        }
        prefsStore?.let { store ->
            viewModelScope.launch {
                val saved = runCatching { store.readPauseOnVideoStart() }
                    .getOrDefault(DataStoreSpotifyPreferencesStore.DEFAULT_PAUSE_ON_VIDEO_START)
                synchronized(pausePrefLock) {
                    if (!hasUserToggledPausePref) {
                        _uiState.update { it.copy(pauseOnVideoStart = saved) }
                    }
                }
            }
        }
    }

    /** Called while a Spotify panel is visible: starts the local session listener + progress tick. */
    fun start() {
        localPlayer.start()
        if (pollJob?.isActive == true) return
        pollJob = viewModelScope.launch {
            var ticks = 0
            while (isActive) {
                delay(PROGRESS_TICK_MS)
                localPlayer.refresh()
                ticks++
                if (ticks % WEB_POLL_TICKS == 0 && _uiState.value.isSignedIn) {
                    refreshNowPlaying()
                }
            }
        }
    }

    fun stop() {
        pollJob?.cancel()
        pollJob = null
        localPlayer.stop()
    }

    // --- Playback & transport (headset local session first; Web API fallback when signed in) ---
    fun togglePlayPause() {
        if (localPlayer.state.value is LocalPlayerState.Active || !_uiState.value.isSignedIn) {
            localPlayer.togglePlayPause()
        } else {
            val playing = _uiState.value.nowPlaying?.isPlaying == true
            launchPlayback(refreshAfter = true) {
                if (playing) api.pausePlayback() else api.resumePlayback()
            }
        }
    }

    fun skipNext() {
        if (localPlayer.state.value is LocalPlayerState.Active || !_uiState.value.isSignedIn) {
            localPlayer.next()
        } else {
            launchPlayback(refreshAfter = true) { api.skipToNext() }
        }
    }

    fun skipPrevious() {
        if (localPlayer.state.value is LocalPlayerState.Active || !_uiState.value.isSignedIn) {
            localPlayer.previous()
        } else {
            launchPlayback(refreshAfter = true) { api.skipToPrevious() }
        }
    }

    fun seekTo(positionMs: Long) {
        val clamped = positionMs.coerceAtLeast(0L)
        if (localPlayer.state.value is LocalPlayerState.Active || !_uiState.value.isSignedIn) {
            localPlayer.seekTo(clamped)
        } else {
            _uiState.update { s -> s.copy(nowPlaying = s.nowPlaying?.copy(progressMs = clamped)) }
            launchPlayback(refreshAfter = false) { api.seekPlayback(clamped) }
        }
    }

    fun refreshLocal() = localPlayer.refresh()

    /** Persists whether video playback automatically pauses active Spotify playback. */
    fun setPauseOnVideoStart(enabled: Boolean) {
        synchronized(pausePrefLock) {
            hasUserToggledPausePref = true
            _uiState.update { it.copy(pauseOnVideoStart = enabled) }
        }
        prefsStore?.let { store ->
            viewModelScope.launch { runCatching { store.writePauseOnVideoStart(enabled) } }
        }
    }

    /** Pauses active Spotify playback when auto-pause is enabled, preferring the local headset session. */
    fun pauseIfPlaying() {
        if (!_uiState.value.pauseOnVideoStart) return
        localPlayer.refresh()
        if (localPlayer.pauseIfPlaying()) return
        if (
            localPlayer.state.value !is LocalPlayerState.Active &&
            _uiState.value.isSignedIn &&
            _uiState.value.nowPlaying?.isPlaying == true
        ) {
            launchPlayback(refreshAfter = true) { api.pausePlayback() }
        }
    }

    // --- Web API / OAuth ---
    fun signIn(openUrl: (String) -> Unit) {
        viewModelScope.launch {
            auth.beginAuthorization()
                .onSuccess(openUrl)
                .onFailure { e -> _uiState.update { it.copy(message = e.message) } }
        }
    }

    fun signOut() {
        viewModelScope.launch {
            auth.signOut()
            checkedSavedUris.clear()
            _uiState.update { clearSignedInContent(it).copy(message = null) }
        }
    }

    fun selectTab(tab: SpotifyTab) {
        _uiState.update { it.copy(selectedTab = tab) }
        if (tab == SpotifyTab.QUEUE && _uiState.value.isSignedIn) {
            refreshQueue()
        }
    }

    fun selectLibraryFilter(filter: SpotifyLibraryFilter) {
        collectionJob?.cancel()
        _uiState.update { it.copy(libraryFilter = filter, openCollection = null) }
    }

    fun closeCollection() {
        collectionJob?.cancel()
        _uiState.update { it.copy(openCollection = null) }
    }

    fun loadBrowse() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val nowPlaying = api.currentlyPlaying()
            val playlists = api.playlists()
            val albums = api.savedAlbums()
            val liked = api.likedSongs()
            val queue = api.queue()

            val likedList = liked.getOrNull()
            val likedUris = likedList?.mapTo(mutableSetOf()) { it.uri }
            if (likedUris != null) {
                checkedSavedUris.addAll(likedUris)
                _uiState.update { it.copy(likedTrackUris = likedUris) }
            }

            val extraUris = buildList {
                nowPlaying.getOrNull()?.track?.uri?.let(::add)
                queue.getOrNull()?.queue?.forEach { add(it.uri) }
            }
            syncSavedFlags(extraUris)

            // Idle playback returning 404 on player endpoints is not a browse error.
            val fatalError = listOf(playlists, albums, liked).firstNotNullOfOrNull { it.exceptionOrNull() }
                ?: listOf(nowPlaying, queue).mapNotNull { it.exceptionOrNull() }
                    .firstOrNull { it !is SpotifyApiException.NotFound }

            _uiState.update { s ->
                s.copy(
                    isLoading = false,
                    nowPlaying = nowPlaying.getOrDefault(s.nowPlaying),
                    playlists = playlists.getOrDefault(s.playlists),
                    savedAlbums = albums.getOrDefault(s.savedAlbums),
                    likedSongs = likedList ?: s.likedSongs,
                    queue = queue.map { it.queue }.getOrDefault(s.queue),
                    message = fatalError?.let(::describe) ?: s.message,
                )
            }
        }
    }

    fun refreshNowPlaying() {
        viewModelScope.launch {
            api.currentlyPlaying()
                .onSuccess { np ->
                    np?.track?.uri?.let { syncSavedFlags(listOf(it)) }
                    _uiState.update { it.copy(nowPlaying = np) }
                }
                .onFailure { e ->
                    if (e !is SpotifyApiException.NotFound) {
                        _uiState.update { it.copy(message = describe(e)) }
                    }
                }
        }
    }

    fun openPlaylist(playlist: SpotifyPlaylist) {
        collectionJob?.cancel()
        collectionJob = viewModelScope.launch {
            _uiState.update {
                it.copy(openCollection = OpenCollection(title = playlist.name, contextUri = playlist.uri, isLoading = true))
            }
            api.playlistTracks(playlist.id)
                .onSuccess { tracks ->
                    syncSavedFlags(tracks.map { it.uri })
                    _uiState.update {
                        if (it.openCollection?.contextUri != playlist.uri) {
                            it
                        } else {
                            it.copy(openCollection = OpenCollection(title = playlist.name, contextUri = playlist.uri, tracks = tracks))
                        }
                    }
                }
                .onFailure { e ->
                    if (e is CancellationException) throw e
                    _uiState.update {
                        if (it.openCollection?.contextUri != playlist.uri) it else it.copy(openCollection = null, message = describe(e))
                    }
                }
        }
    }

    fun openAlbum(album: SpotifyAlbum) {
        collectionJob?.cancel()
        collectionJob = viewModelScope.launch {
            _uiState.update {
                it.copy(openCollection = OpenCollection(title = album.name, contextUri = album.uri, isLoading = true))
            }
            api.albumTracks(album.id, albumName = album.name)
                .onSuccess { tracks ->
                    syncSavedFlags(tracks.map { it.uri })
                    _uiState.update {
                        if (it.openCollection?.contextUri != album.uri) {
                            it
                        } else {
                            it.copy(openCollection = OpenCollection(title = album.name, contextUri = album.uri, tracks = tracks))
                        }
                    }
                }
                .onFailure { e ->
                    if (e is CancellationException) throw e
                    _uiState.update {
                        if (it.openCollection?.contextUri != album.uri) it else it.copy(openCollection = null, message = describe(e))
                    }
                }
        }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { s ->
            if (query.isBlank()) {
                s.copy(searchQuery = query, searchResults = SpotifySearchResults(), hasSearched = false, isSearching = false)
            } else {
                s.copy(searchQuery = query)
            }
        }
    }

    fun submitSearch() {
        val q = _uiState.value.searchQuery.trim()
        if (q.isEmpty()) {
            _uiState.update { it.copy(searchResults = SpotifySearchResults(), hasSearched = false, isSearching = false) }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isSearching = true) }
            api.search(q)
                .onSuccess { results ->
                    syncSavedFlags(results.tracks.map { it.uri })
                    _uiState.update {
                        it.copy(isSearching = false, hasSearched = true, searchResults = results, message = null)
                    }
                }
                .onFailure { e ->
                    _uiState.update { it.copy(isSearching = false, hasSearched = true, message = describe(e)) }
                }
        }
    }

    fun refreshQueue() {
        viewModelScope.launch {
            _uiState.update { it.copy(isQueueLoading = true) }
            api.queue()
                .onSuccess { q ->
                    syncSavedFlags(q.queue.map { it.uri })
                    _uiState.update { s ->
                        s.copy(
                            isQueueLoading = false,
                            queue = q.queue,
                            nowPlaying = s.nowPlaying ?: q.currentlyPlaying?.let { track ->
                                SpotifyNowPlaying(track = track, isPlaying = false, progressMs = 0L, durationMs = track.durationMs)
                            },
                        )
                    }
                }
                .onFailure { e ->
                    _uiState.update { s ->
                        s.copy(
                            isQueueLoading = false,
                            queue = if (e is SpotifyApiException.NotFound) emptyList() else s.queue,
                            message = if (e is SpotifyApiException.NotFound) s.message else describe(e),
                        )
                    }
                }
        }
    }

    fun addToQueue(track: SpotifyTrack) {
        viewModelScope.launch {
            api.addToQueue(track.uri)
                .onSuccess {
                    _uiState.update { it.copy(message = null) }
                    refreshQueue()
                }
                .onFailure { e -> _uiState.update { it.copy(message = describe(e)) } }
        }
    }

    fun toggleLike(track: SpotifyTrack) {
        val uri = track.uri
        if (uri.isBlank() || uri in _uiState.value.pendingLikeUris) return
        val targetSaved = uri !in _uiState.value.likedTrackUris
        viewModelScope.launch {
            _uiState.update { it.copy(pendingLikeUris = it.pendingLikeUris + uri) }
            api.setTrackSaved(uri, saved = targetSaved)
                .onSuccess {
                    checkedSavedUris.add(uri)
                    _uiState.update { s ->
                        val updatedUris = if (targetSaved) s.likedTrackUris + uri else s.likedTrackUris - uri
                        val updatedSongs = if (targetSaved) {
                            if (s.likedSongs.any { it.uri == uri }) s.likedSongs else listOf(track) + s.likedSongs
                        } else {
                            s.likedSongs.filterNot { it.uri == uri }
                        }
                        s.copy(
                            pendingLikeUris = s.pendingLikeUris - uri,
                            likedTrackUris = updatedUris,
                            likedSongs = updatedSongs,
                            message = null,
                        )
                    }
                }
                .onFailure { e ->
                    _uiState.update {
                        it.copy(pendingLikeUris = it.pendingLikeUris - uri, message = describe(e))
                    }
                }
        }
    }

    fun playPlaylist(playlist: SpotifyPlaylist) = launchPlayback(refreshAfter = true) { api.startContext(playlist.uri) }

    fun playAlbum(album: SpotifyAlbum) = launchPlayback(refreshAfter = true) { api.startContext(album.uri) }

    fun playCollection(collection: OpenCollection) = launchPlayback(refreshAfter = true) { api.startContext(collection.contextUri) }

    fun playTrack(track: SpotifyTrack, contextUri: String? = null) = launchPlayback(refreshAfter = true) {
        if (!contextUri.isNullOrBlank()) {
            api.startContext(contextUri, offsetTrackUri = track.uri)
        } else {
            api.startTrack(track.uri)
        }
    }

    fun setClientIdOverride(raw: String) {
        viewModelScope.launch {
            if (config.setOverride(raw)) {
                auth.refreshState()
                _uiState.update { it.copy(clientIdOverride = raw.trim().ifEmpty { null }, message = null) }
            } else {
                _uiState.update { it.copy(message = "Invalid Spotify client id") }
            }
        }
    }

    fun dismissMessage() = _uiState.update { it.copy(message = null) }

    private suspend fun syncSavedFlags(uris: List<String>) {
        val unchecked = uris.filter { it.isNotBlank() && it !in checkedSavedUris }.distinct()
        if (unchecked.isEmpty()) return
        api.areTracksSaved(unchecked).onSuccess { map ->
            checkedSavedUris.addAll(map.keys)
            _uiState.update { s ->
                val next = s.likedTrackUris.toMutableSet()
                map.forEach { (uri, saved) -> if (saved) next.add(uri) else next.remove(uri) }
                s.copy(likedTrackUris = next)
            }
        }
    }

    private fun launchPlayback(refreshAfter: Boolean, block: suspend () -> Result<Unit>) {
        viewModelScope.launch {
            block()
                .onSuccess {
                    _uiState.update { it.copy(message = null) }
                    localPlayer.refresh()
                    if (refreshAfter && _uiState.value.isSignedIn) {
                        refreshNowPlaying()
                    }
                }
                .onFailure { e -> _uiState.update { it.copy(message = describe(e)) } }
        }
    }

    private fun clearSignedInContent(s: SpotifyUiState): SpotifyUiState = s.copy(
        nowPlaying = null,
        playlists = emptyList(),
        savedAlbums = emptyList(),
        openCollection = null,
        likedSongs = emptyList(),
        likedTrackUris = emptySet(),
        searchResults = SpotifySearchResults(),
        hasSearched = false,
        isSearching = false,
        queue = emptyList(),
        isLoading = false,
        isQueueLoading = false,
        pendingLikeUris = emptySet(),
    )

    private fun describe(e: Throwable): String = when (e) {
        is SpotifyApiException.NotFound -> NO_ACTIVE_LOCAL_PLAYER
        is SpotifyApiException.Forbidden -> "Spotify refused the request: Premium and required scopes are needed."
        is SpotifyApiException.Unauthorized, is SpotifyApiException.NotSignedIn -> "Spotify session expired. Sign in again."
        is SpotifyApiException.RateLimited ->
            e.retryAfterSeconds?.let { "Spotify rate limit reached. Retry in ${it}s." }
                ?: "Spotify rate limit reached. Retry shortly."
        else -> e.message ?: "Spotify request failed"
    }

    override fun onCleared() {
        localPlayer.stop()
        super.onCleared()
    }

    companion object {
        const val NO_ACTIVE_LOCAL_PLAYER =
            "No active Spotify playback on this device. Open Spotify here, start a track once, and retry."
        private const val PROGRESS_TICK_MS = 1_000L
        private const val WEB_POLL_TICKS = 5

        fun provideFactory(
            auth: SpotifyAuthService,
            api: SpotifyWebApi,
            localPlayer: LocalSpotifyPlayer,
            config: SpotifyClientConfig,
            prefsStore: SpotifyPreferencesStore? = null,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                SpotifyViewModel(auth, api, localPlayer, config, prefsStore) as T
        }
    }
}
