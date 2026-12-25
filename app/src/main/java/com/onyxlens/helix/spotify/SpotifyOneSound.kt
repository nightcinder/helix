package com.onyxlens.helix.spotify

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * One sound at a time between Spotify and the videos in Helix. Each press for the music and each video that starts
 * takes a turn, and only the newest may still pause the other side or speak, so no older answer undoes a later press.
 * [isOn] is the switch "pause Spotify for video".
 */
internal class SpotifyOneSound(private val isOn: () -> Boolean) {
    var video: VideoSound? = null

    private var turn = 0

    /** The turn of the last play over the Web API that did not fail. */
    private var playTurn = 0

    /** The newest press asked Spotify to play, also when Spotify's answers do not show it yet. */
    val isMusicNewest: Boolean get() = turn > 0 && playTurn == turn

    /** A press that has Spotify play over the Web API. A second try of it is a new press. */
    fun playAsked(): PlayTurn {
        playTurn = ++turn
        return PlayTurn(turn, video.takeIf { isOn() })
    }

    inner class PlayTurn(private val mine: Int, private val videos: VideoSound?) {
        fun taken() {
            if (mine == turn) videos?.musicStarted()
        }

        fun failed() {
            if (mine == playTurn) playTurn = 0
        }
    }

    /** The music of this device was told to play. It does not answer, so the command counts. */
    fun playSent() {
        turn++
        if (isOn()) video?.musicStarted()
    }

    fun pauseAsked() {
        turn++
    }

    /** A video starts. The result says, later, whether that is still the newest thing that happened. */
    fun videoStarted(): () -> Boolean {
        val mine = ++turn
        return { mine == turn }
    }
}

/**
 * Pauses Spotify because a video starts: the music of this device where it has a player, else whatever the account
 * plays elsewhere. [report] gets what went wrong, or null when the music does not play.
 */
internal class SpotifyVideoPause(
    private val api: SpotifyWebApi,
    private val localPlayer: LocalSpotifyPlayer,
    private val uiState: MutableStateFlow<SpotifyUiState>,
    private val playback: SpotifyPlaybackCommands,
    private val sound: SpotifyOneSound,
    private val scope: () -> CoroutineScope,
    private val report: (Throwable?) -> Unit,
) {
    fun run() {
        // A play that Helix has sent may not show in Spotify's answers yet.
        val playAsked = sound.isMusicNewest || uiState.value.nowPlaying?.isPlaying == true
        val newest = sound.videoStarted()
        // The same song pressed again is a new wish now.
        playback.pendingPlayKey = null
        localPlayer.refresh()
        val here = localPlayer.state.value
        if (here is LocalPlayerState.Active) {
            val failed = here.snapshot.isPlaying && !localPlayer.pauseIfPlaying()
            report(IllegalStateException(PLAYER_SILENT).takeIf { failed })
        } else if (uiState.value.isSignedIn) {
            scope().launch {
                val result = playback.withLock { pauseElsewhere(playAsked) }
                if (!newest()) return@launch
                result.onSuccess { paused ->
                    if (paused) playback.pausedForVideo()
                    report(null)
                }.onFailure { report(it.takeIf { e -> e !is SpotifyApiException.NotFound }) }
            }
        }
    }

    /** True when it paused something. Nothing to pause is not a failure. */
    private suspend fun pauseElsewhere(playAsked: Boolean): Result<Boolean> {
        val answer = api.currentlyPlaying()
        val saysStill = answer.isSuccess && answer.getOrNull()?.isPlaying != true
        if (saysStill && !playAsked) return Result.success(false)
        val paused = api.pausePlayback().map { true }
        // Spotify refuses to pause what does not play. After any other failure the music can still start.
        val nothingPlays = saysStill && paused.exceptionOrNull() is SpotifyApiException.Forbidden
        return if (nothingPlays) Result.success(false) else paused
    }

    private companion object {
        const val PLAYER_SILENT = "The Spotify app did not take the command."
    }
}
