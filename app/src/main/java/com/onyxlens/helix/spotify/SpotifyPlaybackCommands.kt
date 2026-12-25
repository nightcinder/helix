package com.onyxlens.helix.spotify

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Serializes Spotify Web API playback commands so Spotify receives them in order, keeps [SpotifyPlayWish] aligned
 * with the command lock, guards duplicate play presses, and rolls back failed optimistic seeks.
 */
internal class SpotifyPlaybackCommands(
    private val api: SpotifyWebApi,
    private val localPlayer: LocalSpotifyPlayer,
    private val uiState: MutableStateFlow<SpotifyUiState>,
    private val scope: () -> CoroutineScope,
    private val nextPlayerTurn: () -> Int,
    private val onWorked: () -> Unit,
    private val onRefreshNowPlaying: () -> Unit,
    private val onFailure: (Throwable, () -> Unit) -> Unit,
    private val sound: SpotifyOneSound,
    clockMs: () -> Long,
) {
    /** Spotify does not promise an order, so a command waits for the one before it. */
    private val mutex = Mutex()
    private val playWish = SpotifyPlayWish(clockMs)

    /** Position before the first in-flight optimistic seek, so a failed seek restores it. */
    internal var pendingSeekOriginMs: Long? = null

    private var seeks = 0

    /** Key of the play command currently in flight, so double-pressing the same button sends once. */
    internal var pendingPlayKey: String? = null

    private val useLocal: Boolean
        get() = localPlayer.state.value is LocalPlayerState.Active || !uiState.value.isSignedIn

    fun reset() {
        pendingSeekOriginMs = null
        pendingPlayKey = null
        playWish.reset()
        sound.pauseTaken()
    }

    suspend fun <T> withLock(block: suspend () -> T): T = mutex.withLock { block() }

    fun togglePlayPause() {
        if (useLocal) {
            if (localPlayer.togglePlayPause() == true) sound.musicStarted()
            return
        }
        val play = uiState.value.nowPlaying?.isPlaying != true
        launch(refreshAfter = true, leaves = play) { if (play) api.resumePlayback() else api.pausePlayback() }
    }

    /** What the button shows when Spotify says that it is [playing]. */
    fun shownPlaying(playing: Boolean): Boolean = playWish.shown(playing)

    private fun showPlaying(playing: Boolean) =
        uiState.update { s -> s.copy(nowPlaying = s.nowPlaying?.copy(isPlaying = playing)) }

    fun skip(next: Boolean) {
        if (useLocal) {
            val sent = if (next) localPlayer.next() else localPlayer.previous()
            if (sent) sound.musicStarted()
        } else {
            playWish.forgetPause()
            val played = sound.playAsked()
            launch(refreshAfter = true, retry = { skip(next) }) {
                (if (next) api.skipToNext() else api.skipToPrevious()).onSuccess { played() }
            }
        }
    }

    /** A video asks for a pause on another device. Hand the number to [pauseEnded]. */
    fun pauseAsked(): Int = playWish.asked(false).also { showPlaying(false) }

    /** [paused] is true when Spotify paused something, and false when nothing played. */
    fun pauseEnded(number: Int, paused: Result<Boolean>) {
        if (paused.isFailure) playWish.failed(number)?.let(::showPlaying) else playWish.worked(number, false)
        if (paused.getOrDefault(false)) {
            nextPlayerTurn()
            onRefreshNowPlaying()
        }
    }

    fun seekTo(positionMs: Long) {
        val clamped = positionMs.coerceAtLeast(0L)
        if (useLocal) {
            localPlayer.seekTo(clamped)
            return
        }
        // A question that is on its way would bring the old position back.
        nextPlayerTurn()
        val seek = ++seeks
        val origin = pendingSeekOriginMs ?: uiState.value.nowPlaying?.progressMs
        pendingSeekOriginMs = origin
        uiState.update { s -> s.copy(nowPlaying = s.nowPlaying?.copy(progressMs = clamped)) }
        launch(
            refreshAfter = false,
            onFailure = {
                // Without an origin, Spotify has told the position since.
                val back = pendingSeekOriginMs.takeIf { seek == seeks }
                if (back != null) {
                    pendingSeekOriginMs = null
                    uiState.update { s -> s.copy(nowPlaying = s.nowPlaying?.copy(progressMs = back)) }
                }
            },
            retry = { seekTo(clamped) },
        ) {
            api.seekPlayback(clamped).onSuccess {
                if (seek == seeks) pendingSeekOriginMs = null
            }
        }
    }

    fun playByHand(key: String, block: suspend () -> Result<Unit>) {
        if (pendingPlayKey == key) return
        pendingPlayKey = key
        launch(
            refreshAfter = true,
            leaves = true,
            onSettled = { if (pendingPlayKey == key) pendingPlayKey = null },
            retry = { playByHand(key, block) },
            block = block,
        )
    }

    /** [leaves] says whether music plays after it, where that is known. */
    fun launch(
        refreshAfter: Boolean,
        leaves: Boolean? = null,
        onFailure: () -> Unit = {},
        onSettled: () -> Unit = {},
        retry: (() -> Unit)? = null,
        block: suspend () -> Result<Unit>,
    ) {
        val wish = leaves?.let(playWish::asked)
        val played = if (leaves == true) sound.playAsked() else null
        if (leaves != null) showPlaying(leaves)
        scope().launch {
            val result = try {
                mutex.withLock {
                    block().onSuccess {
                        played?.invoke()
                        if (leaves == false) sound.pauseTaken()
                    }
                }
            } finally {
                onSettled()
            }
            result
                .onSuccess {
                    if (wish != null) playWish.worked(wish, leaves)
                    onWorked()
                    localPlayer.refresh()
                    // What was asked before the command is old now.
                    nextPlayerTurn()
                    if (refreshAfter) onRefreshNowPlaying()
                }
                .onFailure { e ->
                    wish?.let(playWish::failed)?.let(::showPlaying)
                    onFailure()
                    this@SpotifyPlaybackCommands.onFailure(e) {
                        retry?.invoke() ?: launch(refreshAfter, leaves, onFailure, onSettled, null, block)
                    }
                }
        }
    }
}
