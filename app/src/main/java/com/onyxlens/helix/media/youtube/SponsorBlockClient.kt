package com.onyxlens.helix.media.youtube

import java.net.URI
import java.security.MessageDigest
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

data class SkipSegment(
    val startSec: Double,
    val endSec: Double,
    val category: String,
)

private val VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")

/** Validates and returns a YouTube 11-char video ID, or null if malformed. */
fun normalizeYouTubeVideoId(candidate: String?): String? {
    val trimmed = candidate?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return trimmed.takeIf { VIDEO_ID_REGEX.matches(it) }
}

/** Extracts an 11-char YouTube video ID from watch, shorts, live, embed, or youtu.be URLs. */
fun extractYouTubeVideoId(url: String?): String? {
    val raw = url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val uri = runCatching { URI(raw) }.getOrNull() ?: return null
    val host = uri.host?.lowercase()?.removePrefix("www.")?.removePrefix("m.") ?: return null
    if (host == "youtu.be") {
        val seg = uri.path?.trim('/')?.substringBefore('/')
        return normalizeYouTubeVideoId(seg)
    }
    if (host != "youtube.com" && !host.endsWith(".youtube.com")) return null
    val path = uri.path.orEmpty()
    if (path == "/watch" || path.startsWith("/watch/")) {
        val queryPairs = uri.rawQuery?.split('&').orEmpty()
        for (pair in queryPairs) {
            val eq = pair.indexOf('=')
            if (eq > 0 && pair.substring(0, eq) == "v") {
                return normalizeYouTubeVideoId(pair.substring(eq + 1))
            }
        }
    }
    val prefixes = listOf("/shorts/", "/live/", "/embed/")
    for (prefix in prefixes) {
        if (path.startsWith(prefix)) {
            val id = path.removePrefix(prefix).substringBefore('/').substringBefore('?')
            return normalizeYouTubeVideoId(id)
        }
    }
    return null
}

/** Returns the 4-char lowercase SHA-256 hex prefix required by SponsorBlock's k-anonymity API. */
fun sha256Prefix4(videoId: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(videoId.toByteArray(Charsets.UTF_8))
    return "%02x%02x".format(digest[0], digest[1])
}

/** Parses SponsorBlock's k-anonymity array response and filters skip segments matching [videoId]. */
fun filterSkipSegments(jsonBody: String, videoId: String): List<SkipSegment> {
    val validId = normalizeYouTubeVideoId(videoId) ?: return emptyList()
    val root = runCatching { Json.parseToJsonElement(jsonBody).jsonArray }.getOrNull() ?: return emptyList()
    val result = mutableListOf<SkipSegment>()
    for (entry in root) {
        val obj = runCatching { entry.jsonObject }.getOrNull() ?: continue
        val entryVideoId = obj["videoID"]?.jsonPrimitive?.content ?: continue
        if (entryVideoId != validId) continue
        val segments = obj["segments"] as? JsonArray ?: continue
        for (segElem in segments) {
            val segObj = runCatching { segElem.jsonObject }.getOrNull() ?: continue
            val actionType = segObj["actionType"]?.jsonPrimitive?.content
            if (actionType != null && actionType != "skip") continue
            val bounds = segObj["segment"] as? JsonArray ?: continue
            if (bounds.size < 2) continue
            val start = bounds[0].jsonPrimitive.doubleOrNull ?: continue
            val end = bounds[1].jsonPrimitive.doubleOrNull ?: continue
            if (!start.isFinite() || !end.isFinite() || start < 0.0 || end <= start) continue
            val category = segObj["category"]?.jsonPrimitive?.content ?: "sponsor"
            result += SkipSegment(startSec = start, endSec = end, category = category)
        }
    }
    return result.sortedBy { it.startSec }
}

/** Returns the target end timestamp in seconds when [currentTimeSec] falls inside an active skip segment. */
fun findNextSkipTarget(currentTimeSec: Double, segments: List<SkipSegment>): Double? {
    if (!currentTimeSec.isFinite()) return null
    for (seg in segments) {
        if (currentTimeSec >= seg.startSec && currentTimeSec < seg.endSec - SKIP_END_EPSILON_SEC) {
            return seg.endSec
        }
    }
    return null
}

private const val SKIP_END_EPSILON_SEC = 0.25

/**
 * Fetches SponsorBlock skip segments using the privacy-preserving SHA-256 prefix endpoint.
 * Uses a plain OkHttpClient (no homelab cookies or auth headers).
 */
class SponsorBlockClient(
    private val httpClient: OkHttpClient,
    private val baseUrl: String = DEFAULT_BASE_URL,
) {
    private val cache: MutableMap<String, List<SkipSegment>> = Collections.synchronizedMap(
        object : LinkedHashMap<String, List<SkipSegment>>(MAX_CACHE_SIZE, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<SkipSegment>>?): Boolean =
                size > MAX_CACHE_SIZE
        },
    )

    suspend fun fetchSegments(videoId: String): Result<List<SkipSegment>> {
        val validId = normalizeYouTubeVideoId(videoId)
            ?: return Result.failure(IllegalArgumentException("Invalid YouTube video ID"))
        cache[validId]?.let { return Result.success(it) }

        val prefix = sha256Prefix4(validId)
        val parsedBase = baseUrl.trimEnd('/').toHttpUrlOrNull()
            ?: return Result.failure(IllegalArgumentException("Invalid SponsorBlock base URL"))
        val url = parsedBase.newBuilder()
            .addPathSegment("api")
            .addPathSegment("skipSegments")
            .addPathSegment(prefix)
            .addQueryParameter("categories", CATEGORIES_JSON)
            .build()

        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .get()
            .build()

        return withContext(Dispatchers.IO) {
            runCatching {
                httpClient.newCall(request).execute().use { response ->
                    when (response.code) {
                        200 -> {
                            val body = response.body.string()
                            val segments = filterSkipSegments(body, validId)
                            cache[validId] = segments
                            segments
                        }
                        404 -> {
                            cache[validId] = emptyList()
                            emptyList()
                        }
                        else -> throw IllegalStateException("SponsorBlock HTTP ${response.code}")
                    }
                }
            }
        }
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://sponsor.ajay.app"
        private const val MAX_CACHE_SIZE = 64
        private const val CATEGORIES_JSON = "[\"sponsor\",\"selfpromo\",\"interaction\",\"intro\",\"outro\"]"
    }
}
