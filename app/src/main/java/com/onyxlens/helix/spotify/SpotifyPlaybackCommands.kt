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
    private val currentPlayerTurn: () -> Int,
    private val onWorked: () -> Unit,
    private val onRefreshNowPlaying: () -> Unit,
    private val onFailure: (Throwable, () -> Unit) -> Unit,
    clockMs: () -> Long,
) {
    /** Spotify does not promise an order, so a command waits for the one before it. */
    private val mutex = Mutex()
    private val playWish = SpotifyPlayWish(clockMs)

    /** Position before the first in-flight optimistic seek, so a failed seek restores it. */
    internal var pendingSeekOriginMs: Long? = null

    /** Key of the play command currently in flight, so double-pressing the same button sends once. */
    private var pendingPlayKey: String? = null

    private val useLocal: Boolean
        get() = localPlayer.state.value is LocalPlayerState.Active || !uiState.value.isSignedIn

    fun reset() {
        pendingSeekOriginMs = null
        pendingPlayKey = null
    }

    suspend fun <T> withLock(block: suspend () -> T): T = mutex.withLock { block() }

    fun togglePlayPause() {
        if (useLocal) {
            localPlayer.togglePlayPause()
            return
        }
        scope().launch {
            var targetPlay = false
            mutex.withLock {
                targetPlay = playWish.nextPress(shownPlaying = uiState.value.nowPlaying?.isPlaying == true)
                val result = if (targetPlay) api.resumePlayback() else api.pausePlayback()
                playWish.asked(if (result.isSuccess) targetPlay else null)
                result
            }.onSuccess {
                onSucceeded(refreshAfter = true)
            }.onFailure { e ->
                val retryPlay = targetPlay
                onFailure(e) {
                    launch(refreshAfter = true, leaves = retryPlay) {
                        if (retryPlay) api.resumePlayback() else api.pausePlayback()
                    }
                }
            }
        }
    }

    fun skip(next: Boolean) {
        if (useLocal) {
            if (next) localPlayer.next() else localPlayer.previous()
        } else {
            launch(refreshAfter = true) { if (next) api.skipToNext() else api.skipToPrevious() }
        }
    }

    fun seekTo(positionMs: Long) {
        val clamped = positionMs.coerceAtLeast(0L)
        if (useLocal) {
            localPlayer.seekTo(clamped)
            return
        }
        val seekTurn = nextPlayerTurn()
        val origin = pendingSeekOriginMs ?: uiState.value.nowPlaying?.progressMs
        pendingSeekOriginMs = origin
        uiState.update { s -> s.copy(nowPlaying = s.nowPlaying?.copy(progressMs = clamped)) }
        launch(
            refreshAfter = false,
            onFailure = {
                if (seekTurn == currentPlayerTurn()) {
                    pendingSeekOriginMs = null
                    if (origin != null) {
                        uiState.update { s -> s.copy(nowPlaying = s.nowPlaying?.copy(progressMs = origin)) }
                    }
                }
            },
            retry = { seekTo(clamped) },
        ) {
            api.seekPlayback(clamped).onSuccess {
                if (seekTurn == currentPlayerTurn()) pendingSeekOriginMs = null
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
        scope().launch {
            val result = try {
                mutex.withLock {
                    val answer = block()
                    playWish.asked(if (answer.isSuccess) leaves else null)
                    answer
                }
            } finally {
                onSettled()
            }
            result
                .onSuccess { onSucceeded(refreshAfter) }
                .onFailure { e ->
                    onFailure()
                    this@SpotifyPlaybackCommands.onFailure(e) {
                        retry?.invoke() ?: launch(refreshAfter, leaves, onFailure, onSettled, null, block)
                    }
                }
        }
    }

    private fun onSucceeded(refreshAfter: Boolean) {
        onWorked()
        localPlayer.refresh()
        // What was asked before the command is old now.
        nextPlayerTurn()
        if (refreshAfter) onRefreshNowPlaying()
    }
}
