package com.onyxlens.helix.spotify

import android.graphics.Bitmap
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

enum class SpotifyTab { LIBRARY, LIKES, SEARCH, QUEUE }

enum class SpotifyLibraryFilter { PLAYLISTS, ALBUMS }

/** The lists that are read from Spotify on their own, and can fail on their own. */
enum class SpotifyList { PLAYLISTS, ALBUMS, LIKED, QUEUE }

/** What the current top error notice is about, so only the matching list hides its own Retry. */
enum class SpotifyNoticeTopic { BROWSE, COLLECTION, LIKED, SEARCH, QUEUE, PLAYBACK, LIKE, POLL, AUTH }

@Immutable
data class OpenCollection(
    val title: String,
    val contextUri: String,
    val tracks: List<SpotifyTrack> = emptyList(),
    /** All songs of it, when Spotify said so. [tracks] holds the first ones only. */
    val trackCount: Int? = null,
    val isLoading: Boolean = false,
    /** The songs could not be read, so an empty [tracks] says nothing about the collection. */
    val failed: Boolean = false,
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
    /** What [searchResults] belongs to; the field may hold something newer. */
    val searchedQuery: String = "",
    val queue: List<SpotifyTrack> = emptyList(),
    val isLoading: Boolean = false,
    val isLikedLoading: Boolean = false,
    val isQueueLoading: Boolean = false,
    /** Could not be read the last time, so an empty list says nothing about the account. */
    val failedLists: Set<SpotifyList> = emptySet(),
    /** Added to the queue from here, and not played yet as far as Spotify said. */
    val queuedUris: Set<String> = emptySet(),
    val pendingQueueUris: Set<String> = emptySet(),
    val pendingLikeUris: Set<String> = emptySet(),
    val pauseOnVideoStart: Boolean = DataStoreSpotifyPreferencesStore.DEFAULT_PAUSE_ON_VIDEO_START,
    val message: String? = null,
    /** [SpotifyViewModel.retry] can do again what [message] is about. */
    val canRetry: Boolean = false,
    /** [message] is about a "wait" from Spotify, which [SpotifyViewModel.waitLeftSeconds] counts down. */
    val mustWait: Boolean = false,
    val noticeTopic: SpotifyNoticeTopic? = null,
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
    clockMs: () -> Long = ::steadyClockMs,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        SpotifyUiState(auth = auth.state.value, local = localPlayer.state.value),
    )
    val uiState: StateFlow<SpotifyUiState> = _uiState.asStateFlow()
    private var pollJob: Job? = null

    /** How many places show Spotify now. The phone and the glasses can both do so. */
    private var watchers = 0
    private var browseJob: Job? = null
    private var likedJob: Job? = null
    private var collectionJob: Job? = null
    private var searchJob: Job? = null
    private var queueJob: Job? = null
    private var nowPlayingJob: Job? = null
    private val pollPace = SpotifyPollPace()

    /** What Retry does. */
    private var again: (() -> Unit)? = null

    /** Reloads the currently open collection when its Retry is tapped after the top notice is gone. */
    private var openAgainAction: (() -> Unit)? = null

    /** Everything that needs the sign-in runs in here, so that the end of the sign-in ends it too. */
    private var signedInWork = newSignedInWork()
    private var wasSignedIn = false

    /** Goes up with each like, so that a list that was read before it does not undo it. */
    private var likeChanges = 0

    /** Goes up with each question about the player and each change of it. Only the answer to the last one counts. */
    private var playerTurn = 0
    private var queueTurn = 0

    /** Spotify took these, and needs a moment to list them. The next queue that is shown may miss them. */
    private var justAdded = emptySet<String>()
    private val checkedSavedUris = mutableSetOf<String>()
    private val pausePrefLock = Any()
    private var hasUserToggledPausePref = false
    private val playback = SpotifyPlaybackCommands(
        api = api,
        localPlayer = localPlayer,
        uiState = _uiState,
        scope = { signedInWork },
        nextPlayerTurn = { ++playerTurn },
        onWorked = ::worked,
        onRefreshNowPlaying = ::readNowPlaying,
        onFailure = { e, retry -> fail(e, playerCommand = true, topic = SpotifyNoticeTopic.PLAYBACK, retry = retry) },
        clockMs = clockMs,
    )

    init {
        viewModelScope.launch {
            auth.state.collect { s ->
                _uiState.update { it.copy(auth = s) }
                if (s == SpotifyAuthState.SignedIn) {
                    wasSignedIn = true
                    loadBrowse()
                } else if (s == SpotifyAuthState.SignedOut || s == SpotifyAuthState.NotConfigured) {
                    endSignedInWork(if (wasSignedIn && s == SpotifyAuthState.SignedOut) SIGN_IN_ENDED else null)
                }
            }
        }
        viewModelScope.launch {
            localPlayer.state.collect { s ->
                _uiState.update { it.copy(local = s) }
            }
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

    /**
     * Called while a Spotify panel is visible: starts the local session listener + progress tick. Each call needs its
     * own [stop]; the last one stops the tick.
     */
    fun start() {
        watchers++
        localPlayer.start()
        if (pollJob?.isActive == true) return
        // Nobody followed the music until now, so nobody saw which of these played.
        justAdded = emptySet()
        _uiState.update { it.copy(queuedUris = emptySet()) }
        pollJob = viewModelScope.launch {
            while (isActive) {
                delay(PROGRESS_TICK_MS)
                localPlayer.refresh()
                if (_uiState.value.isSignedIn && pollPace.tick() && nowPlayingJob?.isActive != true) readNowPlaying()
            }
        }
    }

    fun stop() {
        watchers = (watchers - 1).coerceAtLeast(0)
        if (watchers > 0) return
        pollJob?.cancel()
        pollJob = null
        pollPace.askSoon()
        localPlayer.stop()
    }

    // --- Playback & transport (headset local session first; Web API fallback when signed in) ---
    fun togglePlayPause() {
        playback.togglePlayPause()
    }

    fun skipNext() {
        playback.skip(next = true)
    }

    fun skipPrevious() {
        playback.skip(next = false)
    }

    fun seekTo(positionMs: Long) {
        playback.seekTo(positionMs)
    }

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
            playback.launch(refreshAfter = true, leaves = false) { api.pausePlayback() }
        }
    }

    // --- Web API / OAuth ---
    fun signIn(openUrl: (String) -> Unit) {
        viewModelScope.launch {
            auth.beginAuthorization()
                .onSuccess(openUrl)
                .onFailure { e -> tell(e.message, topic = SpotifyNoticeTopic.AUTH) }
        }
    }

    fun signOut() {
        // By hand, so it needs no line about a sign-in that ended.
        wasSignedIn = false
        viewModelScope.launch {
            auth.signOut()
            endSignedInWork(null)
            tell(null)
        }
    }

    fun selectTab(tab: SpotifyTab) {
        if (shouldClearNoticeOnTab(_uiState.value, tab)) tell(null)
        _uiState.update { it.copy(selectedTab = tab) }
        if (tab == SpotifyTab.QUEUE && _uiState.value.isSignedIn) refreshQueue()
    }

    fun selectLibraryFilter(filter: SpotifyLibraryFilter) {
        closeCollection()
        _uiState.update { it.copy(libraryFilter = filter) }
    }

    fun closeCollection() {
        collectionJob?.cancel()
        openAgainAction = null
        // Its Retry would open again what was just closed.
        if (_uiState.value.noticeTopic == SpotifyNoticeTopic.COLLECTION) tell(null)
        _uiState.update { it.copy(openCollection = null) }
    }

    fun retryOpenCollection() {
        openAgainAction?.invoke()
    }

    fun loadBrowse() {
        pollPace.reset()
        browseJob?.cancel()
        likedJob?.cancel()
        browseJob = signedInWork.launch {
            _uiState.update { it.copy(isLoading = true, isLikedLoading = false) }
            val calls = SpotifyCallsInTurn()
            val nowPlaying = calls.ask(::askPlayer)
            val playlists = calls.ask { api.playlists() }
            val albums = calls.ask { api.savedAlbums() }
            val liked = calls.ask { likedSongsNow() }
            val unsure = liked.getOrNull()?.let(::recordLikedSnapshot).orEmpty()
            val turnOfQueue = ++queueTurn
            val queue = calls.ask { api.queue() }
            syncSavedFlags(collectSavedCheckUris(unsure, nowPlaying.getOrNull(), queue.getOrNull()))
            val snap = BrowseSnapshot(nowPlaying, playlists, albums, liked, queue, turnOfQueue == queueTurn)
            snap.firstError()?.let { fail(it, topic = SpotifyNoticeTopic.BROWSE, retry = ::loadBrowse) } ?: worked()
            _uiState.update { mergeBrowseResult(it, snap, justAdded) }
            if (snap.queueSongs != null) justAdded = emptySet()
        }
    }

    private fun recordLikedSnapshot(songs: List<SpotifyTrack>): Set<String> {
        // The list holds the newest ones only. The others may still be liked, so they are asked for by name.
        val uris = songs.mapTo(mutableSetOf()) { it.uri }
        val unsure = _uiState.value.likedTrackUris - uris
        checkedSavedUris.removeAll(unsure)
        checkedSavedUris.addAll(uris)
        _uiState.update { it.copy(likedSongs = songs, likedTrackUris = it.likedTrackUris + uris) }
        return unsure
    }

    fun refreshLiked() {
        likedJob?.cancel()
        _uiState.update { it.copy(isLikedLoading = true) }
        likedJob = signedInWork.launch {
            likedSongsNow()
                .onSuccess { songs ->
                    val unsure = recordLikedSnapshot(songs)
                    _uiState.update {
                        it.copy(isLikedLoading = false, failedLists = it.failedLists - SpotifyList.LIKED)
                    }
                    syncSavedFlags(unsure.toList())
                    worked()
                }
                .onFailure { e ->
                    _uiState.update {
                        it.copy(isLikedLoading = false, failedLists = it.failedLists + SpotifyList.LIKED)
                    }
                    fail(e, topic = SpotifyNoticeTopic.LIKED, retry = ::refreshLiked)
                }
        }
    }

    /** Reads the liked songs, and reads them again when a like changed them on the way. */
    private suspend fun likedSongsNow(): Result<List<SpotifyTrack>> {
        while (true) {
            val before = likeChanges
            val songs = api.likedSongs()
            if (songs.isFailure || before == likeChanges) return songs
        }
    }

    /** Asks what plays, and shows it unless something newer is known by then. */
    private suspend fun askPlayer(): Result<SpotifyNowPlaying?> {
        val turn = ++playerTurn
        return api.currentlyPlaying().onSuccess { np ->
            if (turn != playerTurn) return@onSuccess
            playback.pendingSeekOriginMs = null
            val shown = np?.copy(isPlaying = playback.shownPlaying(np.isPlaying))
            val playing = np?.track?.uri
            if (playing != _uiState.value.nowPlaying?.track?.uri) forgetPlayed(playing)
            _uiState.update { if (it.isSignedIn) it.copy(nowPlaying = shown) else it }
        }
    }

    /** [playing] began, so it left the queue, and so did what was added before it. */
    private fun forgetPlayed(playing: String?) {
        val marks = _uiState.value.queuedUris
        if (playing !in marks) return
        val left = marks.toList().dropWhile { it != playing }.drop(1).toSet()
        justAdded = justAdded intersect left
        _uiState.update { it.copy(queuedUris = left) }
    }

    private fun readNowPlaying() {
        nowPlayingJob?.cancel()
        nowPlayingJob = signedInWork.launch {
            val answer = askPlayer()
            answer.onSuccess { np -> np?.track?.uri?.let { syncSavedFlags(listOf(it)) } }
            val error = answer.exceptionOrNull()
            pollPace.ended(error)
            // This runs every few seconds. It speaks once, not over something else, and takes its own line back.
            if (error != null) {
                tellPollFailure()
            } else if (_uiState.value.noticeTopic == SpotifyNoticeTopic.POLL) {
                tell(null)
            }
        }
    }

    /** As soon as the line is free. */
    private fun tellPollFailure() {
        if (_uiState.value.message != null) return
        val error = pollPace.takeNews() ?: return
        fail(error, topic = SpotifyNoticeTopic.POLL, retry = ::readNowPlaying)
    }

    fun openPlaylist(playlist: SpotifyPlaylist) {
        val again = { openPlaylist(playlist) }
        openTracks(playlist.name, playlist.uri, playlist.trackCount, { api.playlistTracks(playlist.id) }, again)
    }

    fun openAlbum(album: SpotifyAlbum) {
        val again = { openAlbum(album) }
        openTracks(album.name, album.uri, album.trackCount, { api.albumTracks(album.id, album.name) }, again)
    }

    private fun openTracks(
        title: String,
        contextUri: String,
        trackCount: Int?,
        load: suspend () -> Result<List<SpotifyTrack>>,
        openAgain: () -> Unit,
    ) {
        collectionJob?.cancel()
        openAgainAction = openAgain
        val empty = OpenCollection(title = title, contextUri = contextUri, trackCount = trackCount)
        _uiState.update { it.copy(openCollection = empty.copy(isLoading = true)) }
        collectionJob = signedInWork.launch {
            load()
                .onSuccess { tracks ->
                    syncSavedFlags(tracks.map { it.uri })
                    worked()
                    _uiState.update { it.copy(openCollection = empty.copy(tracks = tracks)) }
                }
                .onFailure { e ->
                    _uiState.update { it.copy(openCollection = empty.copy(failed = true)) }
                    fail(e, topic = SpotifyNoticeTopic.COLLECTION, retry = openAgain)
                }
        }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
        if (query.isBlank()) submitSearch()
    }

    fun submitSearch() {
        val q = _uiState.value.searchQuery.trim()
        searchJob?.cancel()
        if (q.isEmpty()) {
            clearSearchResults()
            if (_uiState.value.noticeTopic == SpotifyNoticeTopic.SEARCH) tell(null)
            return
        }
        _uiState.update { it.copy(isSearching = true) }
        searchJob = signedInWork.launch {
            api.search(q)
                .onSuccess { results ->
                    syncSavedFlags(results.tracks.map { it.uri })
                    worked()
                    _uiState.update {
                        it.copy(isSearching = false, hasSearched = true, searchedQuery = q, searchResults = results)
                    }
                }
                .onFailure { e ->
                    // The results of an earlier search would read as the answer to this one.
                    clearSearchResults()
                    fail(e, topic = SpotifyNoticeTopic.SEARCH, retry = ::submitSearch)
                }
        }
    }

    private fun clearSearchResults() = _uiState.update {
        it.copy(isSearching = false, hasSearched = false, searchedQuery = "", searchResults = SpotifySearchResults())
    }

    fun refreshQueue() {
        justAdded = emptySet()
        readQueue(byHand = true)
    }

    private fun readQueue(byHand: Boolean) {
        queueJob?.cancel()
        _uiState.update { it.copy(isQueueLoading = true) }
        queueJob = signedInWork.launch {
            val turn = ++queueTurn
            val pTurn = playerTurn
            val answer = api.queue()
            if (turn != queueTurn) {
                _uiState.update { it.copy(isQueueLoading = false) }
                return@launch
            }
            val error = answer.exceptionOrNull()
            val songs = if (error is SpotifyApiException.NotFound) emptyList() else answer.getOrNull()?.queue
            syncSavedFlags(songs.orEmpty().map { it.uri })
            val current = answer.getOrNull()?.currentlyPlaying?.takeIf { pTurn == playerTurn }
            _uiState.update { mergeQueueResult(it, songs, current, justAdded) }
            if (songs != null) justAdded = emptySet()
            if (error != null && songs == null) {
                fail(error, topic = SpotifyNoticeTopic.QUEUE, retry = ::refreshQueue)
            } else if (byHand || _uiState.value.noticeTopic == SpotifyNoticeTopic.QUEUE) {
                worked()
            }
        }
    }

    fun addToQueue(track: SpotifyTrack) {
        val uri = track.uri
        if (uri.isBlank() || uri in _uiState.value.pendingQueueUris) return
        _uiState.update { it.copy(pendingQueueUris = it.pendingQueueUris + uri) }
        signedInWork.launch {
            playback.withLock { api.addToQueue(uri) }
                .onSuccess {
                    worked()
                    _uiState.update {
                        it.copy(pendingQueueUris = it.pendingQueueUris - uri, queuedUris = it.queuedUris + uri)
                    }
                    justAdded = justAdded + uri
                    readQueue(byHand = false)
                }
                .onFailure { e ->
                    _uiState.update { it.copy(pendingQueueUris = it.pendingQueueUris - uri) }
                    fail(e, playerCommand = true, topic = SpotifyNoticeTopic.PLAYBACK) { addToQueue(track) }
                }
        }
    }

    fun toggleLike(track: SpotifyTrack) {
        val uri = track.uri
        if (uri.isBlank() || uri in _uiState.value.pendingLikeUris) return
        val targetSaved = uri !in _uiState.value.likedTrackUris
        _uiState.update { it.copy(pendingLikeUris = it.pendingLikeUris + uri) }
        signedInWork.launch {
            api.setTrackSaved(uri, saved = targetSaved)
                .onSuccess {
                    checkedSavedUris.add(uri)
                    likeChanges++
                    worked()
                    _uiState.update { applyLikeResult(it, track, targetSaved) }
                }
                .onFailure { e ->
                    _uiState.update { it.copy(pendingLikeUris = it.pendingLikeUris - uri) }
                    fail(e, topic = SpotifyNoticeTopic.LIKE) { toggleLike(track) }
                }
        }
    }

    fun playPlaylist(playlist: SpotifyPlaylist) = playByHand("context:${playlist.uri}") {
        api.startContext(playlist.uri)
    }

    fun playAlbum(album: SpotifyAlbum) = playByHand("context:${album.uri}") { api.startContext(album.uri) }

    fun playCollection(collection: OpenCollection) = playByHand("context:${collection.contextUri}") {
        api.startContext(collection.contextUri)
    }

    fun playTrack(track: SpotifyTrack, contextUri: String? = null) =
        playByHand("track:${track.uri}:${contextUri.orEmpty()}") {
            if (!contextUri.isNullOrBlank()) {
                api.startContext(contextUri, offsetTrackUri = track.uri)
            } else {
                api.startTrack(track.uri)
            }
        }

    private fun playByHand(key: String, block: suspend () -> Result<Unit>) {
        playback.playByHand(key, block)
    }

    fun setClientIdOverride(raw: String) {
        viewModelScope.launch {
            if (config.setOverride(raw)) {
                auth.refreshState()
                _uiState.update { it.copy(clientIdOverride = raw.trim().ifEmpty { null }) }
                tell(null)
            } else {
                tell("Invalid Spotify client id")
            }
        }
    }

    fun dismissMessage() = tell(null)

    /** Does once more what the message on screen is about. */
    fun retry() {
        val action = again ?: return
        pollPace.reset()
        tell(null)
        action()
    }

    /** Puts one line on screen, or takes it away. [retry] is what Retry next to it does. */
    private fun tell(
        line: String?,
        mustWait: Boolean = false,
        topic: SpotifyNoticeTopic? = null,
        retry: (() -> Unit)? = null,
    ) {
        again = retry
        _uiState.update {
            it.copy(
                message = line,
                canRetry = retry != null,
                mustWait = mustWait,
                noticeTopic = if (line != null) topic else null,
            )
        }
        if (line == null) tellPollFailure()
    }

    private fun fail(
        error: Throwable,
        playerCommand: Boolean = false,
        topic: SpotifyNoticeTopic? = null,
        retry: () -> Unit,
    ) = tell(
        spotifyProblem(error, playerCommand),
        mustWait = error is SpotifyApiException.RateLimited,
        topic = topic,
        retry = retry,
    )

    /** For the line on screen while [SpotifyUiState.mustWait]. */
    fun waitLeftSeconds(): Long = api.waitLeftSeconds()

    /** Spotify took something the user asked for, so an older failure is no longer news. */
    private fun worked() {
        pollPace.reset()
        tell(null)
    }

    private fun newSignedInWork(): CoroutineScope =
        CoroutineScope(viewModelScope.coroutineContext + SupervisorJob(viewModelScope.coroutineContext.job))

    private fun endSignedInWork(line: String?) {
        wasSignedIn = false
        openAgainAction = null
        justAdded = emptySet()
        playback.reset()
        signedInWork.cancel()
        signedInWork = newSignedInWork()
        checkedSavedUris.clear()
        pollPace.reset()
        _uiState.update(::clearSignedInContent)
        if (line != null) tell(line, topic = SpotifyNoticeTopic.AUTH) else if (again != null) tell(null)
    }

    private suspend fun syncSavedFlags(uris: List<String>) {
        val unchecked = uris.filter { it.isNotBlank() && it !in checkedSavedUris }.distinct()
        if (unchecked.isEmpty()) return
        api.areTracksSaved(unchecked).onSuccess { answer ->
            // A like that was changed in the meantime is newer than this answer.
            val map = answer.filterKeys { it !in checkedSavedUris }
            checkedSavedUris.addAll(map.keys)
            _uiState.update { s ->
                val next = s.likedTrackUris.toMutableSet()
                map.forEach { (uri, saved) -> if (saved) next.add(uri) else next.remove(uri) }
                s.copy(likedTrackUris = next)
            }
        }
    }

    override fun onCleared() {
        localPlayer.stop()
        super.onCleared()
    }

    companion object {
        const val NO_ACTIVE_LOCAL_PLAYER =
            "No active Spotify playback on this device. Open Spotify here, start a track once, and retry."
        internal const val SIGN_IN_ENDED = "The Spotify sign-in has ended. Connect again."
        private const val PROGRESS_TICK_MS = 1_000L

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

private class BrowseSnapshot(
    val nowPlaying: Result<SpotifyNowPlaying?>,
    val playlists: Result<List<SpotifyPlaylist>>,
    val albums: Result<List<SpotifyAlbum>>,
    val liked: Result<List<SpotifyTrack>>,
    val queue: Result<SpotifyQueueState>,
    val queueIsNew: Boolean,
) {
    // With nothing playing, the player answers 404. That is an empty queue, not a failure.
    val queueError: Throwable? = queue.exceptionOrNull().takeIf { queueIsNew && it !is SpotifyApiException.NotFound }
    val queueSongs: List<SpotifyTrack>? = when {
        !queueIsNew -> null
        queue.exceptionOrNull() is SpotifyApiException.NotFound -> emptyList()
        else -> queue.getOrNull()?.queue
    }

    fun failedLists(): Set<SpotifyList> = buildSet {
        if (playlists.isFailure) add(SpotifyList.PLAYLISTS)
        if (albums.isFailure) add(SpotifyList.ALBUMS)
        if (liked.isFailure) add(SpotifyList.LIKED)
        if (queueError != null) add(SpotifyList.QUEUE)
    }

    fun firstError(): Throwable? =
        listOf(playlists, albums, liked).firstNotNullOfOrNull { it.exceptionOrNull() }
            ?: queueError
            ?: nowPlaying.exceptionOrNull().takeIf { it !is SpotifyApiException.NotFound }
}

private fun collectSavedCheckUris(
    unsure: Set<String>,
    nowPlaying: SpotifyNowPlaying?,
    queue: SpotifyQueueState?,
): List<String> = buildList {
    addAll(unsure)
    nowPlaying?.track?.uri?.let(::add)
    queue?.queue?.forEach { add(it.uri) }
}

private fun mergeBrowseResult(s: SpotifyUiState, snap: BrowseSnapshot, justAdded: Set<String>): SpotifyUiState {
    val failed = snap.failedLists()
    return s.copy(
        isLoading = false,
        playlists = snap.playlists.getOrDefault(s.playlists),
        savedAlbums = snap.albums.getOrDefault(s.savedAlbums),
        queue = snap.queueSongs ?: s.queue,
        queuedUris = s.marksFor(snap.queueSongs, justAdded),
        failedLists = if (snap.queueIsNew) failed else failed + s.failedLists.filter { it == SpotifyList.QUEUE },
    )
}

/** Without [songs] the queue is not known, and the marks stay. */
private fun SpotifyUiState.marksFor(songs: List<SpotifyTrack>?, justAdded: Set<String>): Set<String> {
    if (songs == null) return queuedUris
    val listed = songs.mapTo(mutableSetOf()) { it.uri }
    return queuedUris.filterTo(mutableSetOf()) { it in listed || it in justAdded }
}

private fun mergeQueueResult(
    s: SpotifyUiState,
    songs: List<SpotifyTrack>?,
    currentlyPlaying: SpotifyTrack?,
    justAdded: Set<String>,
): SpotifyUiState {
    val shown = songs ?: s.queue
    val current = currentlyPlaying?.let { track ->
        SpotifyNowPlaying(track, isPlaying = false, progressMs = 0L, durationMs = track.durationMs)
    }
    return s.copy(
        isQueueLoading = false,
        queue = shown,
        queuedUris = s.marksFor(songs, justAdded),
        failedLists = if (songs == null) s.failedLists + SpotifyList.QUEUE else s.failedLists - SpotifyList.QUEUE,
        nowPlaying = s.nowPlaying ?: current,
    )
}

private fun applyLikeResult(s: SpotifyUiState, track: SpotifyTrack, targetSaved: Boolean): SpotifyUiState {
    val uri = track.uri
    val updatedUris = if (targetSaved) s.likedTrackUris + uri else s.likedTrackUris - uri
    val updatedSongs = if (targetSaved) {
        if (s.likedSongs.any { it.uri == uri }) s.likedSongs else listOf(track) + s.likedSongs
    } else {
        s.likedSongs.filterNot { it.uri == uri }
    }
    return s.copy(pendingLikeUris = s.pendingLikeUris - uri, likedTrackUris = updatedUris, likedSongs = updatedSongs)
}

private fun shouldClearNoticeOnTab(state: SpotifyUiState, tab: SpotifyTab): Boolean =
    !state.mustWait && when (state.noticeTopic) {
        SpotifyNoticeTopic.QUEUE -> tab != SpotifyTab.QUEUE
        SpotifyNoticeTopic.LIKED -> tab != SpotifyTab.LIKES
        SpotifyNoticeTopic.SEARCH -> tab != SpotifyTab.SEARCH
        SpotifyNoticeTopic.COLLECTION -> tab != SpotifyTab.LIBRARY
        else -> false
    }

private fun clearSignedInContent(s: SpotifyUiState): SpotifyUiState = s.copy(
    nowPlaying = null,
    playlists = emptyList(),
    savedAlbums = emptyList(),
    openCollection = null,
    likedSongs = emptyList(),
    likedTrackUris = emptySet(),
    searchQuery = "",
    searchedQuery = "",
    searchResults = SpotifySearchResults(),
    hasSearched = false,
    isSearching = false,
    queue = emptyList(),
    isLoading = false,
    isLikedLoading = false,
    isQueueLoading = false,
    failedLists = emptySet(),
    queuedUris = emptySet(),
    pendingQueueUris = emptySet(),
    pendingLikeUris = emptySet(),
)
