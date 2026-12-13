package com.onyxlens.helix.spotify

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

data class SpotifyPlaylist(
    val id: String,
    val name: String,
    val uri: String,
    val trackCount: Int?,
    val owner: String = "",
)

data class SpotifyAlbum(
    val id: String,
    val name: String,
    val artists: String,
    val uri: String,
    val trackCount: Int? = null,
)

data class SpotifyTrack(
    val id: String,
    val name: String,
    val artists: String,
    val uri: String,
    val album: String = "",
    val durationMs: Long = 0L,
)

@Immutable
data class SpotifyNowPlaying(
    val track: SpotifyTrack?,
    val isPlaying: Boolean,
    val progressMs: Long,
    val durationMs: Long,
)

@Immutable
data class SpotifySearchResults(
    val tracks: List<SpotifyTrack> = emptyList(),
    val playlists: List<SpotifyPlaylist> = emptyList(),
    val albums: List<SpotifyAlbum> = emptyList(),
) {
    val isEmpty: Boolean get() = tracks.isEmpty() && playlists.isEmpty() && albums.isEmpty()
}

@Immutable
data class SpotifyQueueState(
    val currentlyPlaying: SpotifyTrack? = null,
    val queue: List<SpotifyTrack> = emptyList(),
)

sealed class SpotifyApiException(message: String) : Exception(message) {
    class NotSignedIn : SpotifyApiException("Not signed in to Spotify")
    class Unauthorized : SpotifyApiException("Spotify session expired")
    class Forbidden : SpotifyApiException("Spotify refused the request (Premium required or missing scope)")
    class NotFound : SpotifyApiException("No active Spotify player or resource not found")
    class RateLimited(val retryAfterSeconds: Long? = null) :
        SpotifyApiException(
            retryAfterSeconds?.let { "Spotify rate limit reached (retry after ${it}s)" }
                ?: "Spotify rate limit reached",
        )
    class Http(val code: Int) : SpotifyApiException("Spotify API error (HTTP $code)")
    class Network(detail: String) : SpotifyApiException("Spotify network error: $detail")
    class Malformed : SpotifyApiException("Unexpected Spotify response")
}

/**
 * Music-only Spotify Web API client (Bearer PKCE tokens, one transparent refresh + retry on 401).
 * Uses Spotify's unified `/v1/me/library` endpoints for likes and `limit=10` for Development Mode search.
 */
class SpotifyWebApi(
    private val client: OkHttpClient,
    private val tokens: SpotifyTokenSource,
    private val baseUrl: String = DEFAULT_BASE_URL,
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Currently playing music track (`null` when 204 No Content or non-music item). */
    suspend fun currentlyPlaying(): Result<SpotifyNowPlaying?> =
        call("GET", listOf("v1", "me", "player", "currently-playing")).mapCatching { body ->
            if (body.isBlank()) return@mapCatching null
            val root = parseObject(body)
            val playingType = root.str("currently_playing_type")
            val itemObj = root["item"] as? JsonObject
            val track = if (playingType == null || playingType == "track") itemObj?.let(::parseTrack) else null
            val isPlaying = root.bool("is_playing") == true
            val progressMs = (root.long("progress_ms") ?: 0L).coerceAtLeast(0L)
            val durationMs = track?.durationMs
                ?: (itemObj?.long("duration_ms") ?: 0L).coerceAtLeast(0L)
            SpotifyNowPlaying(
                track = track,
                isPlaying = isPlaying,
                progressMs = progressMs,
                durationMs = durationMs,
            )
        }

    suspend fun playlists(limit: Int = PAGE): Result<List<SpotifyPlaylist>> =
        getObject(listOf("v1", "me", "playlists"), mapOf("limit" to "${limit.coerceIn(1, PAGE)}")).mapCatching { root ->
            root.items().mapNotNull(::parsePlaylist)
        }

    suspend fun playlistTracks(playlistId: String, limit: Int = PAGE): Result<List<SpotifyTrack>> =
        getObject(
            listOf("v1", "playlists", playlistId, "items"),
            mapOf("limit" to "${limit.coerceIn(1, PAGE)}"),
        ).mapCatching { root ->
            root.items().mapNotNull { entry ->
                val wrapper = entry as? JsonObject ?: return@mapNotNull null
                val trackObj = (wrapper["item"] ?: wrapper["track"]) as? JsonObject ?: return@mapNotNull null
                parseTrack(trackObj)
            }
        }

    suspend fun savedAlbums(limit: Int = PAGE): Result<List<SpotifyAlbum>> =
        getObject(listOf("v1", "me", "albums"), mapOf("limit" to "${limit.coerceIn(1, PAGE)}")).mapCatching { root ->
            root.items().mapNotNull { entry ->
                val wrapper = entry as? JsonObject ?: return@mapNotNull null
                val albumObj = (wrapper["album"] as? JsonObject) ?: wrapper
                parseAlbum(albumObj)
            }
        }

    suspend fun albumTracks(albumId: String, albumName: String = "", limit: Int = PAGE): Result<List<SpotifyTrack>> =
        getObject(
            listOf("v1", "albums", albumId, "tracks"),
            mapOf("limit" to "${limit.coerceIn(1, PAGE)}"),
        ).mapCatching { root ->
            root.items().mapNotNull { entry ->
                val trackObj = entry as? JsonObject ?: return@mapNotNull null
                parseTrack(trackObj, fallbackAlbum = albumName)
            }
        }

    suspend fun likedSongs(limit: Int = PAGE): Result<List<SpotifyTrack>> =
        getObject(listOf("v1", "me", "tracks"), mapOf("limit" to "${limit.coerceIn(1, PAGE)}")).mapCatching { root ->
            root.items().mapNotNull { entry ->
                val wrapper = entry as? JsonObject ?: return@mapNotNull null
                val trackObj = (wrapper["track"] ?: wrapper["item"]) as? JsonObject ?: return@mapNotNull null
                parseTrack(trackObj)
            }
        }

    suspend fun search(query: String, limit: Int = SEARCH_LIMIT): Result<SpotifySearchResults> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return Result.success(SpotifySearchResults())
        val capped = limit.coerceIn(1, SEARCH_LIMIT)
        return getObject(
            listOf("v1", "search"),
            mapOf(
                "q" to trimmed,
                "type" to "track,album,playlist",
                "limit" to "$capped",
            ),
        ).mapCatching { root ->
            val tracks = (root["tracks"] as? JsonObject)?.items().orEmpty().mapNotNull {
                (it as? JsonObject)?.let(::parseTrack)
            }
            val playlists = (root["playlists"] as? JsonObject)?.items().orEmpty().mapNotNull(::parsePlaylist)
            val albums = (root["albums"] as? JsonObject)?.items().orEmpty().mapNotNull {
                (it as? JsonObject)?.let(::parseAlbum)
            }
            SpotifySearchResults(tracks = tracks, playlists = playlists, albums = albums)
        }
    }

    suspend fun queue(): Result<SpotifyQueueState> =
        call("GET", listOf("v1", "me", "player", "queue")).mapCatching { body ->
            if (body.isBlank()) return@mapCatching SpotifyQueueState()
            val root = parseObject(body)
            val current = (root["currently_playing"] as? JsonObject)?.let(::parseTrack)
            val upcoming = (root["queue"] as? JsonArray).orEmpty().mapNotNull {
                (it as? JsonObject)?.let(::parseTrack)
            }
            SpotifyQueueState(currentlyPlaying = current, queue = upcoming)
        }

    suspend fun addToQueue(trackUri: String): Result<Unit> =
        call("POST", listOf("v1", "me", "player", "queue"), query = mapOf("uri" to trackUri)).map { }

    /** Checks whether [uris] are saved in the user's library (batched at 40 URIs per request). */
    suspend fun areTracksSaved(uris: List<String>): Result<Map<String, Boolean>> {
        val distinct = uris.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (distinct.isEmpty()) return Result.success(emptyMap())
        val result = LinkedHashMap<String, Boolean>(distinct.size)
        for (chunk in distinct.chunked(LIBRARY_BATCH)) {
            val body = call(
                "GET",
                listOf("v1", "me", "library", "contains"),
                query = mapOf("uris" to chunk.joinToString(",")),
            ).getOrElse { return Result.failure(it) }
            val arr = runCatching { json.parseToJsonElement(body).jsonArray }
                .getOrElse { return Result.failure(SpotifyApiException.Malformed()) }
            if (arr.size != chunk.size) return Result.failure(SpotifyApiException.Malformed())
            chunk.forEachIndexed { idx, uri ->
                val saved = (arr[idx] as? JsonPrimitive)?.booleanOrNull
                    ?: return Result.failure(SpotifyApiException.Malformed())
                result[uri] = saved
            }
        }
        return Result.success(result)
    }

    /** Saves or removes [uri] in the user's library via Spotify's unified `/v1/me/library` endpoint. */
    suspend fun setTrackSaved(uri: String, saved: Boolean): Result<Unit> =
        call(
            method = if (saved) "PUT" else "DELETE",
            segments = listOf("v1", "me", "library"),
            query = mapOf("uris" to uri),
        ).map { }

    /** Starts [contextUri] (playlist or album) on the active session, optionally starting at [offsetTrackUri]. */
    suspend fun startContext(contextUri: String, offsetTrackUri: String? = null): Result<Unit> {
        val payload = buildJsonObject {
            put("context_uri", contextUri)
            if (!offsetTrackUri.isNullOrBlank()) {
                put("offset", buildJsonObject { put("uri", offsetTrackUri) })
            }
        }.toString()
        return call("PUT", listOf("v1", "me", "player", "play"), body = payload).map { }
    }

    suspend fun startTrack(trackUri: String): Result<Unit> =
        call(
            "PUT",
            listOf("v1", "me", "player", "play"),
            body = buildJsonObject { put("uris", JsonArray(listOf(JsonPrimitive(trackUri)))) }.toString(),
        ).map { }

    suspend fun resumePlayback(): Result<Unit> =
        call("PUT", listOf("v1", "me", "player", "play")).map { }

    suspend fun pausePlayback(): Result<Unit> =
        call("PUT", listOf("v1", "me", "player", "pause")).map { }

    suspend fun skipToNext(): Result<Unit> =
        call("POST", listOf("v1", "me", "player", "next")).map { }

    suspend fun skipToPrevious(): Result<Unit> =
        call("POST", listOf("v1", "me", "player", "previous")).map { }

    suspend fun seekPlayback(positionMs: Long): Result<Unit> =
        call(
            "PUT",
            listOf("v1", "me", "player", "seek"),
            query = mapOf("position_ms" to "${positionMs.coerceAtLeast(0L)}"),
        ).map { }

    private suspend fun getObject(
        segments: List<String>,
        query: Map<String, String> = emptyMap(),
    ): Result<JsonObject> = call("GET", segments, query).mapCatching(::parseObject)

    private fun parseObject(body: String): JsonObject =
        runCatching { json.parseToJsonElement(body).jsonObject }
            .getOrElse { throw SpotifyApiException.Malformed() }

    private suspend fun call(
        method: String,
        segments: List<String>,
        query: Map<String, String> = emptyMap(),
        body: String? = null,
    ): Result<String> = withContext(Dispatchers.IO) {
        var token = tokens.accessToken() ?: return@withContext Result.failure(SpotifyApiException.NotSignedIn())
        for (attempt in 0..1) {
            val url = buildUrl(segments, query)
            val requestBody = when {
                body != null -> body.toRequestBody(JSON_MEDIA)
                method == "POST" || method == "PUT" -> EMPTY_BODY
                else -> null
            }
            val request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .method(method, requestBody)
                .build()
            val (code, text, retryAfter) = try {
                client.newCall(request).execute().use { resp ->
                    Triple(
                        resp.code,
                        resp.body.string(),
                        resp.header("Retry-After")?.trim()?.toLongOrNull(),
                    )
                }
            } catch (e: IOException) {
                return@withContext Result.failure(SpotifyApiException.Network(e.message ?: "I/O error"))
            }
            when {
                code in 200..299 -> return@withContext Result.success(text)
                code == 401 && attempt == 0 ->
                    token = tokens.refreshAfterUnauthorized(token) ?: break
                code == 401 -> break
                code == 403 -> return@withContext Result.failure(SpotifyApiException.Forbidden())
                code == 404 -> return@withContext Result.failure(SpotifyApiException.NotFound())
                code == 429 -> return@withContext Result.failure(SpotifyApiException.RateLimited(retryAfter))
                else -> return@withContext Result.failure(SpotifyApiException.Http(code))
            }
        }
        Result.failure(SpotifyApiException.Unauthorized())
    }

    private fun buildUrl(segments: List<String>, query: Map<String, String>): HttpUrl =
        baseUrl.toHttpUrl().newBuilder().apply {
            segments.forEach { addPathSegment(it) }
            query.forEach { (k, v) -> addQueryParameter(k, v) }
        }.build()

    private fun parsePlaylist(element: JsonElement): SpotifyPlaylist? {
        val o = element as? JsonObject ?: return null
        val id = o.str("id")?.takeIf { it.isNotBlank() } ?: return null
        val total = ((o["items"] ?: o["tracks"]) as? JsonObject)?.get("total")?.jsonPrimitive?.intOrNull
        val owner = (o["owner"] as? JsonObject)?.str("display_name").orEmpty()
        val uri = o.str("uri")?.takeIf { it.isNotBlank() } ?: "spotify:playlist:$id"
        return SpotifyPlaylist(id = id, name = o.str("name").orEmpty(), uri = uri, trackCount = total, owner = owner)
    }

    private fun parseAlbum(o: JsonObject): SpotifyAlbum? {
        val id = o.str("id")?.takeIf { it.isNotBlank() } ?: return null
        val artists = parseArtists(o)
        val uri = o.str("uri")?.takeIf { it.isNotBlank() } ?: "spotify:album:$id"
        val total = o["total_tracks"]?.jsonPrimitive?.intOrNull
        return SpotifyAlbum(id = id, name = o.str("name").orEmpty(), artists = artists, uri = uri, trackCount = total)
    }

    private fun parseTrack(o: JsonObject, fallbackAlbum: String = ""): SpotifyTrack? {
        val itemType = o.str("type")
        if (itemType != null && itemType != "track") return null
        if (o.bool("is_local") == true) return null
        val id = o.str("id")?.takeIf { it.isNotBlank() } ?: return null
        val artists = parseArtists(o)
        val albumName = (o["album"] as? JsonObject)?.str("name")?.takeIf { it.isNotBlank() } ?: fallbackAlbum
        val uri = o.str("uri")?.takeIf { it.isNotBlank() } ?: "spotify:track:$id"
        val durationMs = (o.long("duration_ms") ?: 0L).coerceAtLeast(0L)
        return SpotifyTrack(
            id = id,
            name = o.str("name").orEmpty(),
            artists = artists,
            uri = uri,
            album = albumName,
            durationMs = durationMs,
        )
    }

    private fun parseArtists(o: JsonObject): String =
        (o["artists"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonObject)?.str("name")?.takeIf(String::isNotBlank) }
            .joinToString(", ")

    private fun JsonObject.items(): List<JsonElement> = (this["items"] as? JsonArray).orEmpty()

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull

    companion object {
        const val DEFAULT_BASE_URL = "https://api.spotify.com"
        const val SEARCH_LIMIT = 10
        const val LIBRARY_BATCH = 40
        private const val PAGE = 50
        private val JSON_MEDIA = "application/json".toMediaType()
        private val EMPTY_BODY = ByteArray(0).toRequestBody(null)
    }
}
