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

    var turn = 0
        private set

    /** A press that has Spotify play over the Web API. Run what comes back once Spotify has taken it. */
    fun playAsked(): () -> Unit {
        val mine = ++turn
        val videos = video.takeIf { isOn() } ?: return {}
        return { if (mine == turn) videos.musicStarted() }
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
        val newest = sound.videoStarted()
        // A play that Helix has sent may not show in Spotify's answers yet.
        val playAsked = playback.pendingPlayKey != null || uiState.value.nowPlaying?.isPlaying == true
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
        // Spotify refuses to pause what does not play.
        return if (saysStill && paused.exceptionOrNull() is SpotifyApiException.Forbidden) Result.success(false) else paused
    }

    private companion object {
        const val PLAYER_SILENT = "The Spotify app did not take the command."
    }
}
