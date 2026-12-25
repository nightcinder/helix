package com.onyxlens.helix.testmode

import android.graphics.Bitmap
import android.os.SystemClock
import com.onyxlens.helix.spotify.LocalPlaybackSnapshot
import com.onyxlens.helix.spotify.LocalSessionSource
import com.onyxlens.helix.spotify.LocalSpotifySession
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The Spotify app on this device, without sound. It is one player for both ways to it: the media session, and the
 * sample account of [SampleSpotifyServer]. It starts over with the process.
 */
internal class SampleSpotifyApp(
    private val clockMs: () -> Long = SystemClock::elapsedRealtime,
) : LocalSessionSource, LocalSpotifySession {
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val pictures = mutableMapOf<String, Bitmap>()

    private var access = true
    private var installed = true
    private var open = true
    private var songs = SampleMusic.playlists.first().songs
    private var index = 0
    private var added = 0
    private var playing = false
    private var positionMs = START_MS
    private var sinceMs = 0L

    // --- The media session ---
    @Synchronized
    override fun hasNotificationAccess(): Boolean = access

    @Synchronized
    override fun isSpotifyInstalled(): Boolean = installed

    @Synchronized
    override fun spotifySession(): LocalSpotifySession? = takeIf { access && open }

    override fun addChangeListener(onChange: () -> Unit): () -> Unit {
        listeners += onChange
        return { listeners -= onChange }
    }

    @Synchronized
    override fun snapshot(): LocalPlaybackSnapshot {
        val song = songs[index]
        return LocalPlaybackSnapshot(
            title = song.name,
            artist = song.artist,
            album = SampleMusic.albumOf(song),
            artwork = pictures.getOrPut(song.id) { picture(song.id) },
            isPlaying = playing,
            positionMs = position(),
            durationMs = song.durationMs,
            mediaId = song.uri,
        )
    }

    override fun play() = change {
        // This one takes the command and stays silent, as a player that lost its connection does.
        if (songs[index].id != SampleMusic.STUCK_SONG) setPlaying(true)
    }

    override fun pause() = change { setPlaying(false) }

    override fun next() = change { goTo(index + 1) }

    override fun previous() = change { goTo(index - 1) }

    override fun seekTo(positionMs: Long) = change { moveTo(positionMs) }

    // --- The account ---
    /** The song in the player, or null when no player is open. */
    @Synchronized
    fun loaded(): SampleSong? = songs[index].takeIf { open }

    @Synchronized
    fun upNext(): List<SampleSong> = songs.drop(index + 1)

    fun start(list: List<SampleSong>, first: Int) = change {
        // Only the account gets here without notification access, and it can wake the app.
        if (!access) open = true
        songs = list
        added = 0
        goTo(first)
        setPlaying(true)
    }

    fun queue(song: SampleSong) = change {
        added++
        songs = songs.toMutableList().apply { add(index + added, song) }
    }

    /** One of the states a real device can be in. False when [id] is an ordinary song. */
    fun tryState(id: String): Boolean {
        when (id) {
            SampleMusic.NO_ACCESS -> change { set(access = false, installed = true, open = false) }
            SampleMusic.NO_APP -> change { set(access = true, installed = false, open = false) }
            SampleMusic.NOT_OPEN -> change { set(access = true, installed = true, open = false) }
            SampleMusic.ALL_BACK -> change { set(access = true, installed = true, open = true) }
            else -> return false
        }
        return true
    }

    private fun set(access: Boolean, installed: Boolean, open: Boolean) {
        this.access = access
        this.installed = installed
        this.open = open
        setPlaying(false)
    }

    private fun change(block: () -> Unit) {
        synchronized(this, block)
        listeners.forEach { it() }
    }

    private fun setPlaying(on: Boolean) {
        moveTo(position())
        playing = on
    }

    private fun moveTo(ms: Long) {
        positionMs = ms
        sinceMs = clockMs()
    }

    private fun goTo(place: Int) {
        index = place.coerceIn(songs.indices)
        added = (added - 1).coerceAtLeast(0)
        moveTo(0L)
    }

    /** A song that is over stays at its end: nobody is there to start the next one. */
    private fun position(): Long {
        val gone = if (playing) clockMs() - sinceMs else 0L
        return (positionMs + gone).coerceIn(0L, songs[index].durationMs)
    }

    private fun picture(id: String): Bitmap = Bitmap.createBitmap(PICTURE_PX, PICTURE_PX, Bitmap.Config.ARGB_8888)
        .apply { eraseColor(PICTURE_COLORS[id.hashCode().mod(PICTURE_COLORS.size)]) }

    private companion object {
        const val START_MS = 42_000L
        const val PICTURE_PX = 64
        val PICTURE_COLORS = intArrayOf(0xFF7A4B3A.toInt(), 0xFF3A5E7A.toInt(), 0xFF4E6B3C.toInt(), 0xFF6A4A78.toInt())
    }
}
