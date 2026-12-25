package com.onyxlens.helix.testmode

import com.onyxlens.helix.auth.CryptoStore
import com.onyxlens.helix.auth.InMemoryCryptoStore
import com.onyxlens.helix.spotify.SpotifyAuthService
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.util.concurrent.atomic.AtomicBoolean

private const val NO_CONTENT = 204
private const val SIGN_IN_OVER = 400
private const val NO_TOKEN = 401
private const val REFUSED = 403
private const val TOO_MANY = 429
private const val BAD_GATEWAY = 502

/** One answer of the sample account. A null [body] is an answer without one. */
private class Answer(val status: Int, val body: JsonElement? = null, val delayMs: Long = 0)

private val taken = Answer(NO_CONTENT)

/**
 * The Spotify Web API for test mode, without a network. The real client runs on top. The shapes are those of the
 * reference on developer.spotify.com, as far as Helix reads them. See `docs/testing.md` for what goes wrong where.
 */
internal class SampleSpotifyServer(
    private val app: SampleSpotifyApp,
    private val pause: (Long) -> Unit = Thread::sleep,
) : Interceptor {
    private val liked = LinkedHashSet(SampleMusic.likedAtFirst)
    private val brokenListFails = AtomicBoolean(true)

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val answer = answer(request)
        if (answer.delayMs > 0) pause(answer.delayMs)
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(answer.status)
            .message("test mode")
            .apply { if (answer.status == TOO_MANY) header("Retry-After", RETRY_AFTER_SECONDS) }
            .body(answer.body?.toString().orEmpty().toResponseBody(JSON_TYPE))
            .build()
    }

    private fun answer(request: Request): Answer {
        val path = request.url.encodedPath.removePrefix("/v1/")
        return when {
            path == "/api/token" -> Answer(SIGN_IN_OVER, buildJsonObject { put("error", "invalid_grant") })
            path.startsWith("me/player/") -> player(path.removePrefix("me/player/"), request)
            path == "me/playlists" -> found(items(SampleMusic.playlists.map(::listJson)))
            path == "me/albums" -> found(items(SampleMusic.albums.map { wrapped("album", listJson(it)) }))
            path == "me/tracks" -> found(items(likedSongs().map { wrapped("track", songJson(it)) }))
            path.startsWith("me/library") -> library(path, request)
            path == "search" -> search(request.url.queryParameter("q").orEmpty().trim())
            else -> songsOf(path)
        }
    }

    // --- The player ---
    private fun player(call: String, request: Request): Answer {
        val song = app.loaded()
        return when {
            call == "play" && request.body?.contentLength() != 0L -> start(request)
            call == "currently-playing" -> if (song == null) taken else found(nowPlaying(song))
            song == null -> Answer(NOT_FOUND)
            call == "queue" && request.method == "GET" -> found(queue(song))
            else -> {
                command(call, request)
                taken
            }
        }
    }

    private fun command(call: String, request: Request) {
        when (call) {
            "play" -> app.play()
            "pause" -> app.pause()
            "next" -> app.next()
            "previous" -> app.previous()
            "seek" -> app.seekTo(request.url.queryParameter("position_ms")?.toLongOrNull() ?: 0L)
            "queue" -> song(request.url.queryParameter("uri"))?.let(app::queue)
        }
    }

    private fun start(request: Request): Answer {
        val body = Json.parseToJsonElement(Buffer().also { request.body?.writeTo(it) }.readUtf8()).jsonObject
        val first = (body["offset"] as? JsonObject)?.text("uri") ?: body["uris"]?.jsonArray?.firstOrNull()?.text()
        val songs = body.text("context_uri")?.let(SampleMusic::list)?.songs ?: listOfNotNull(song(first))
        val index = songs.indexOfFirst { it.uri == first }.coerceAtLeast(0)
        val song = songs.getOrNull(index)
        return when {
            song == null -> Answer(NOT_FOUND)
            song.id == SampleMusic.REFUSED_SONG -> Answer(REFUSED)
            app.tryState(song.id) -> taken
            // Without notification access the app still plays. Without the app nothing does.
            app.loaded() == null && app.hasNotificationAccess() -> Answer(NOT_FOUND)
            else -> {
                app.start(songs, index)
                taken
            }
        }
    }

    private fun nowPlaying(song: SampleSong) = buildJsonObject {
        val now = app.snapshot()
        put("is_playing", now.isPlaying)
        put("progress_ms", now.positionMs)
        put("currently_playing_type", "track")
        put("item", songJson(song))
    }

    private fun queue(song: SampleSong) = buildJsonObject {
        put("currently_playing", songJson(song))
        putJsonArray("queue") { app.upNext().forEach { add(songJson(it)) } }
    }

    // --- The library ---
    private fun library(path: String, request: Request): Answer {
        val uris = request.url.queryParameter("uris").orEmpty().split(",")
        return synchronized(liked) {
            when {
                path.endsWith("/contains") -> found(buildJsonArray { uris.forEach { add(JsonPrimitive(it in liked)) } })
                request.method == "DELETE" -> taken.also { liked.removeAll(uris.toSet()) }
                else -> taken.also { liked.addAll(uris) }
            }
        }
    }

    private fun likedSongs(): List<SampleSong> = synchronized(liked) { liked.mapNotNull(::song).reversed() }

    private fun songsOf(path: String): Answer {
        val (kind, id) = path.split("/").let { it.first() to it.getOrNull(1) }
        val list = SampleMusic.list("spotify:${kind.removeSuffix("s")}:$id")
        return when {
            list == null -> Answer(NOT_FOUND)
            id == SampleMusic.BROKEN_LIST && brokenListFails.getAndSet(false) -> Answer(BAD_GATEWAY)
            list.album -> found(items(list.songs.map(::songJson)))
            else -> Answer(
                OK,
                items(list.songs.map { wrapped("item", songJson(it)) }),
                delayMs = if (id == SampleMusic.SLOW_LIST) SLOW_MS else 0L,
            )
        }
    }

    private fun search(words: String): Answer = when (words) {
        "too fast" -> Answer(TOO_MANY)
        "sign out" -> Answer(NO_TOKEN)
        else -> found(
            buildJsonObject {
                fun matches(name: String) = name.contains(words, ignoreCase = true)
                put("tracks", items(SampleMusic.songs.filter { matches(it.name) }.take(RESULTS).map(::songJson)))
                put("albums", items(SampleMusic.albums.filter { matches(it.name) }.map(::listJson)))
                put("playlists", items(SampleMusic.playlists.filter { matches(it.name) }.map(::listJson)))
            },
        )
    }

    companion object {
        private const val SLOW_MS = 4_000L
        private const val RESULTS = 10
        private const val RETRY_AFTER_SECONDS = "20"
        private val JSON_TYPE = "application/json".toMediaType()

        fun client(server: SampleSpotifyServer): OkHttpClient = OkHttpClient.Builder().addInterceptor(server).build()

        /** Signed in from the start. In memory, so that the real sign-in on this device stays as it is. */
        fun signedInStore(): CryptoStore = InMemoryCryptoStore().also { store ->
            runBlocking {
                store.putString(SpotifyAuthService.KEY_ACCESS, "test-mode")
                store.putString(SpotifyAuthService.KEY_REFRESH, "test-mode")
                store.putString(SpotifyAuthService.KEY_EXPIRY, Long.MAX_VALUE.toString())
                store.putString(SpotifyAuthService.KEY_SCOPES, SpotifyAuthService.SCOPES.joinToString(" "))
            }
        }
    }
}

private fun found(body: JsonElement) = Answer(OK, body)

private fun song(uri: String?): SampleSong? = SampleMusic.songs.firstOrNull { it.uri == uri }

private fun JsonElement.text(): String? = jsonPrimitive.contentOrNull

private fun items(all: List<JsonElement>) = buildJsonObject { putJsonArray("items") { all.forEach { add(it) } } }

private fun wrapped(key: String, body: JsonObject) = buildJsonObject { put(key, body) }

private fun songJson(song: SampleSong): JsonObject = buildJsonObject {
    put("id", song.id)
    put("type", "track")
    put("name", song.name)
    put("uri", song.uri)
    put("duration_ms", song.durationMs)
    putJsonObject("album") { put("name", SampleMusic.albumOf(song)) }
    putJsonArray("artists") { addJsonObject { put("name", song.artist) } }
}

private fun listJson(list: SampleList): JsonObject = buildJsonObject {
    put("id", list.id)
    put("name", list.name)
    put("uri", list.uri)
    if (list.album) {
        put("total_tracks", list.songs.size)
        putJsonArray("artists") { addJsonObject { put("name", list.songs.first().artist) } }
    } else {
        putJsonObject("items") { put("total", list.songs.size) }
        putJsonObject("owner") { put("display_name", "Test mode") }
    }
}
