package com.onyxlens.helix.testmode

/** A song of the sample account. */
internal data class SampleSong(val id: String, val name: String, val artist: String, val seconds: Long = 200) {
    val uri: String get() = "spotify:track:$id"
    val durationMs: Long get() = seconds * 1_000
}

/** A playlist or an album. */
internal data class SampleList(val id: String, val name: String, val songs: List<SampleSong>, val album: Boolean) {
    val uri: String get() = if (album) "spotify:album:$id" else "spotify:playlist:$id"
}

/** What the sample account holds. Some of it is awkward on purpose, see `docs/testing.md`. */
internal object SampleMusic {
    const val BROKEN_LIST = "broken"
    const val SLOW_LIST = "slow"
    const val STUCK_SONG = "stuck"
    const val REFUSED_SONG = "refused"
    const val NO_ACCESS = "no-access"
    const val NO_APP = "no-app"
    const val NOT_OPEN = "not-open"
    const val ALL_BACK = "all-back"
    private const val ROAD_SONGS = 50

    private val first = SampleSong("first", "First light", "The Early Birds", seconds = 184)
    private val kettle = SampleSong("kettle", "Kettle song", "The Early Birds", seconds = 212)
    private val rain = SampleSong("rain", "Rain on the roof, played on one very long and very slow piano", "A. Sample")
    private val stuck = SampleSong(STUCK_SONG, "Stuck record", "A. Sample", seconds = 61)

    private fun playlist(id: String, name: String, vararg songs: SampleSong) =
        SampleList(id, name, songs.toList(), album = false)

    val playlists = listOf(
        // The same song twice, which a playlist may hold.
        playlist("morning", "Morning coffee", first, kettle, rain, stuck, first),
        SampleList("road", "Long drive", List(ROAD_SONGS) { road(it + 1) }, album = false),
        playlist("empty", "Empty playlist"),
        playlist(BROKEN_LIST, "Broken playlist", kettle, first),
        playlist(SLOW_LIST, "Slow playlist", rain, kettle),
        playlist(
            "states",
            "Try a state",
            SampleSong(NO_ACCESS, "Take notification access away", "Play to try it"),
            SampleSong(NO_APP, "Remove the Spotify app", "Play to try it"),
            SampleSong(NOT_OPEN, "Close the Spotify app", "Play to try it"),
            SampleSong(ALL_BACK, "Put everything back", "Play to try it"),
            SampleSong(REFUSED_SONG, "Be refused", "Play to try it"),
        ),
    )

    val albums = listOf(SampleList("early", "Early", listOf(first, kettle), album = true))

    val songs: List<SampleSong> = playlists.flatMap { it.songs }.distinct()

    val likedAtFirst: List<String> = listOf(first.uri, rain.uri)

    fun list(uri: String): SampleList? = (playlists + albums).firstOrNull { it.uri == uri }

    fun albumOf(song: SampleSong): String =
        albums.firstOrNull { song in it.songs }?.name ?: "Single"

    private fun road(number: Int) = SampleSong("road-$number", "Road song $number", "Four Wheels")
}
