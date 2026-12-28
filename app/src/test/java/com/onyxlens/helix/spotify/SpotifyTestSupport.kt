package com.onyxlens.helix.spotify

import androidx.lifecycle.viewModelScope
import com.onyxlens.helix.auth.InMemoryCryptoStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

internal fun MockWebServer.baseUrl(): String = url("/").toString().trimEnd('/')

internal class TestEnv(
    val server: MockWebServer,
    val scope: CoroutineScope,
    clientId: String = "abcdef0123456789abcdef0123456789",
    val clock: () -> Long = { 1_000_000L },
) {
    val store = InMemoryCryptoStore()
    val config = SpotifyClientConfig(buildClientId = clientId, store = store)
    val auth = SpotifyAuthService(
        client = OkHttpClient(),
        store = store,
        config = config,
        scope = scope,
        accountsBaseUrl = server.baseUrl(),
        clock = clock,
    )

    /** The clock of a "wait" from Spotify. It stands still until a test moves it. */
    val steadyMs = AtomicLong()
    val api = SpotifyWebApi(OkHttpClient(), auth, server.baseUrl(), clockMs = steadyMs::get)

    suspend fun signInVia(state: String? = null, code: String = "auth-code"): SpotifyCallbackResult {
        val url = auth.beginAuthorization().getOrThrow()
        val realState = state ?: url.substringAfter("state=").substringBefore('&')
        return auth.handleCallback(
            "${SpotifyAuthService.REDIRECT_URI}?code=${URLEncoder.encode(code, "UTF-8")}&state=$realState",
        )
    }
}

internal fun tokenJson(
    access: String,
    refresh: String? = "refresh-1",
    expiresIn: Long = 3600,
    scope: String? = SpotifyAuthService.SCOPES.joinToString(" "),
) = buildString {
    append("""{"access_token":"$access","token_type":"Bearer","expires_in":$expiresIn""")
    if (refresh != null) append(""","refresh_token":"$refresh"""")
    if (scope != null) append(""","scope":"$scope"""")
    append("}")
}

internal fun MockWebServer.enqueueInitialBrowse(
    nowPlayingBody: String? = null,
    playlistsBody: String = """{"items":[]}""",
    albumsBody: String = """{"items":[]}""",
    likedBody: String = """{"items":[]}""",
    queueBody: String = """{"currently_playing":null,"queue":[]}""",
) {
    if (nowPlayingBody == null) {
        enqueue(MockResponse().setResponseCode(204))
    } else {
        enqueue(MockResponse().setBody(nowPlayingBody))
    }
    enqueue(MockResponse().setBody(playlistsBody))
    enqueue(MockResponse().setBody(albumsBody))
    enqueue(MockResponse().setBody(likedBody))
    enqueue(MockResponse().setBody(queueBody))
}

private const val NO_CONTENT = 204

/** Answers by path. What a test does not name gets the answer of an account with nothing in it. */
internal class FakeSpotify : Dispatcher() {
    /** By "GET /v1/me/playlists". */
    val answers = ConcurrentHashMap<String, () -> MockResponse>()

    /** Like [answers], for a reply that depends on the request (for example its bearer token). */
    val requestAnswers = ConcurrentHashMap<String, (RecordedRequest) -> MockResponse>()
    val asked = CopyOnWriteArrayList<String>()

    fun timesAsked(key: String): Int = asked.count { it == key }

    override fun dispatch(request: RecordedRequest): MockResponse {
        val path = request.requestUrl?.encodedPath.orEmpty()
        val key = "${request.method} $path"
        asked += key
        return requestAnswers[key]?.invoke(request)
            ?: answers[key]?.invoke()
            ?: when {
                path == TOKEN -> MockResponse().setBody(tokenJson("a"))
                request.method != "GET" || key == PLAYING -> MockResponse().setResponseCode(NO_CONTENT)
                key == QUEUE -> MockResponse().setBody("""{"currently_playing":null,"queue":[]}""")
                path.endsWith("/contains") -> {
                    val uris = request.requestUrl?.queryParameter("uris").orEmpty().split(",")
                    MockResponse().setBody(uris.joinToString(",", "[", "]") { "false" })
                }
                else -> MockResponse().setBody("""{"items":[]}""")
            }
    }

    companion object {
        const val TOKEN = "/api/token"
        const val PLAYING = "GET /v1/me/player/currently-playing"
        const val PLAYLISTS = "GET /v1/me/playlists"
        const val QUEUE = "GET /v1/me/player/queue"
        const val SEARCH = "GET /v1/search"
        const val PLAY = "PUT /v1/me/player/play"
        const val PAUSE = "PUT /v1/me/player/pause"
    }
}

internal fun status(code: Int): MockResponse = MockResponse().setResponseCode(code)

internal fun trackJson(id: String, name: String = "Song $id"): String =
    """{"id":"$id","type":"track","name":"$name","uri":"spotify:track:$id","duration_ms":200000,"artists":[]}"""

/** What Spotify says is playing. */
internal fun playingJson(id: String, playing: Boolean, progressMs: Long = 10_000L): MockResponse {
    val item = trackJson(id)
    return MockResponse().setBody(
        """{"is_playing":$playing,"progress_ms":$progressMs,"currently_playing_type":"track","item":$item}""",
    )
}

/** The Web API runs on real IO threads, so wait on real time rather than the test scheduler. */
internal suspend fun SpotifyViewModel.await(predicate: (SpotifyUiState) -> Boolean) {
    withContext(Dispatchers.Default) { withTimeout(WAIT_MS) { uiState.first(predicate) } }
}

/** Ends what these still do. An answer on its way needs the main dispatcher, so call it before that one is reset. */
internal fun stopAll(models: List<SpotifyViewModel>) = runBlocking {
    withTimeout(WAIT_MS) { models.forEach { it.viewModelScope.coroutineContext.job.cancelAndJoin() } }
}

/** Long enough for an answer that must not come. */
internal suspend fun letAnswersArrive(ms: Long = SETTLE_MS) = withContext(Dispatchers.Default) { delay(ms) }

private const val WAIT_MS = 5_000L
private const val SETTLE_MS = 300L
