package com.onyxlens.helix.spotify

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * One sound at a time between Spotify and the videos in Helix: what starts last plays, and the other side pauses.
 * Spotify gets one command after the other, so what counts is what it took and not what was pressed.
 * [isOn] is the switch "pause Spotify for video".
 */
internal class SpotifyOneSound(private val isOn: () -> Boolean) {
    var video: VideoSound? = null

    private var videoStarts = 0

    /** The last command that Spotify took over the Web API leaves music on. Its answers can still say otherwise. */
    var isMusicTaken = false
        private set

    /** A press that has Spotify play. Run what comes back once Spotify took it. A video that started since stays. */
    fun playAsked(): () -> Unit {
        val before = videoStarts
        return {
            isMusicTaken = true
            if (before == videoStarts) musicStarted()
        }
    }

    fun pauseTaken() {
        isMusicTaken = false
    }

    /** Also for the music of this device: it does not answer, so the command counts. */
    fun musicStarted() {
        if (isOn()) video?.musicStarted()
    }

    /** A video starts. The result says, later, whether another one started since. */
    fun videoStarted(): () -> Boolean {
        val mine = ++videoStarts
        return { mine == videoStarts }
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
        // The same song pressed again is a new wish now.
        playback.pendingPlayKey = null
        localPlayer.refresh()
        val here = localPlayer.state.value
        if (here is LocalPlayerState.Active) {
            val failed = here.snapshot.isPlaying && !localPlayer.pauseIfPlaying()
            report(IllegalStateException(PLAYER_SILENT).takeIf { failed })
        } else if (uiState.value.isSignedIn) {
            val wish = playback.pauseAsked()
            scope().launch {
                val result = playback.withLock { pauseElsewhere().onSuccess { sound.pauseTaken() } }
                playback.pauseEnded(wish, result)
                // The pause for a newer video comes right after this one, and speaks for both.
                if (newest()) report(result.exceptionOrNull().takeIf { it !is SpotifyApiException.NotFound })
            }
        }
    }

    /** True when it paused something. Nothing to pause is not a failure. */
    private suspend fun pauseElsewhere(): Result<Boolean> {
        val answer = api.currentlyPlaying()
        val saysStill = answer.isSuccess && answer.getOrNull()?.isPlaying != true
        // A play that Spotify just took may not show in its answers yet.
        if (saysStill && !sound.isMusicTaken) return Result.success(false)
        val paused = api.pausePlayback().map { true }
        // Spotify refuses to pause what does not play. After any other failure the music can still start.
        val nothingPlays = saysStill && paused.exceptionOrNull() is SpotifyApiException.Forbidden
        return if (nothingPlays) Result.success(false) else paused
    }

    private companion object {
        const val PLAYER_SILENT = "The Spotify app did not take the command."
    }
}
