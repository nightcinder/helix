package com.onyxlens.helix.spotify

import android.graphics.Bitmap
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

@Immutable
data class LocalPlaybackSnapshot(
    val title: String,
    val artist: String,
    val album: String,
    val artwork: Bitmap?,
    val isPlaying: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val mediaId: String = "",
)

/** Local headset playback state read from the `com.spotify.music` media session; independent of OAuth. */
@Immutable
sealed interface LocalPlayerState {
    /** Notification Listener access not granted: MediaSessionManager cannot list other apps' sessions. */
    data object NeedsNotificationAccess : LocalPlayerState

    /** Access granted but no Spotify session (app missing when [installed] is false, else not running). */
    data class LocalPlayerUnavailable(val installed: Boolean) : LocalPlayerState

    data class Active(val snapshot: LocalPlaybackSnapshot) : LocalPlayerState
}

interface LocalSpotifySession {
    fun snapshot(): LocalPlaybackSnapshot
    fun play()
    fun pause()
    fun next()
    fun previous()
    fun seekTo(positionMs: Long)
}

/** Seam over `MediaSessionManager` so the player is unit-testable with doubles. */
interface LocalSessionSource {
    fun hasNotificationAccess(): Boolean
    fun isSpotifyInstalled(): Boolean
    fun spotifySession(): LocalSpotifySession?

    /** Registers a change callback; returns an unregister function. */
    fun addChangeListener(onChange: () -> Unit): () -> Unit
}

class LocalSpotifyPlayer(private val source: LocalSessionSource) {
    private val _state = MutableStateFlow(compute())
    val state: StateFlow<LocalPlayerState> = _state.asStateFlow()
    private var unregister: (() -> Unit)? = null

    /** Re-reads the session (also called by the UI's progress tick). */
    fun refresh() {
        _state.value = compute()
    }

    /** Starts reacting to session changes while a panel is visible. */
    fun start() {
        if (unregister == null && source.hasNotificationAccess()) {
            unregister = runCatching { source.addChangeListener(::refresh) }.getOrNull()
        }
        refresh()
    }

    fun stop() {
        unregister?.invoke()
        unregister = null
    }

    /** True when the player was told to play, false when to pause, null when it could not be told. */
    fun togglePlayPause(): Boolean? {
        var play: Boolean? = null
        withSession { s ->
            val wanted = !s.snapshot().isPlaying
            if (wanted) s.play() else s.pause()
            play = wanted
        }
        return play
    }

    /** Pauses active local Spotify playback; returns true only if an active playing session was paused. */
    fun pauseIfPlaying(): Boolean {
        val session = runCatching { source.spotifySession() }.getOrNull() ?: return false
        val isPlaying = runCatching { session.snapshot().isPlaying }.getOrDefault(false)
        if (!isPlaying) return false
        val paused = runCatching { session.pause() }.isSuccess
        refresh()
        return paused
    }
    fun next() = withSession { it.next() }
    fun previous() = withSession { it.previous() }
    fun seekTo(positionMs: Long) = withSession { it.seekTo(positionMs.coerceAtLeast(0L)) }

    /** Whether the player was told: there is one, and it took the command. */
    private fun withSession(block: (LocalSpotifySession) -> Unit): Boolean {
        val sent = runCatching { source.spotifySession()?.also(block) != null }.getOrDefault(false)
        refresh()
        return sent
    }

    private fun compute(): LocalPlayerState {
        if (!source.hasNotificationAccess()) return LocalPlayerState.NeedsNotificationAccess
        val session = runCatching { source.spotifySession() }.getOrElse {
            return LocalPlayerState.NeedsNotificationAccess // SecurityException: access revoked mid-flight
        } ?: return LocalPlayerState.LocalPlayerUnavailable(installed = source.isSpotifyInstalled())
        return LocalPlayerState.Active(session.snapshot())
    }
}
