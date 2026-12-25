package com.onyxlens.helix.ui.spotify

import com.onyxlens.helix.auth.InMemoryCryptoStore
import com.onyxlens.helix.spotify.LocalSpotifyPlayer
import com.onyxlens.helix.spotify.LocalSpotifyPlayerTest.FakeSession
import com.onyxlens.helix.spotify.LocalSpotifyPlayerTest.FakeSource
import com.onyxlens.helix.spotify.SpotifyAuthService
import com.onyxlens.helix.spotify.SpotifyClientConfig
import com.onyxlens.helix.spotify.SpotifyViewModel
import com.onyxlens.helix.spotify.SpotifyWebApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

/** The real view model on a Spotify that answers from memory, for tests that draw it. */
internal class SpotifyRig(signedIn: Boolean = true, clientId: String = "abcdef0123456789abcdef0123456789") {
    /** Status and body by "GET /v1/me/playlists". Without one, the account is empty and commands work. */
    val answers = ConcurrentHashMap<String, Pair<Int, String>>()

    /** "PUT /v1/me/player/play {body}" */
    val asked = CopyOnWriteArrayList<String>()
    val session = FakeSession(playing = true)
    val source = FakeSource(session = null)

    /** The clock of Spotify's "wait" and of the music around a video. It stands still until a test moves it. */
    val steadyMs = AtomicLong()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val client = OkHttpClient.Builder().addInterceptor(::answer).build()
    private val store = InMemoryCryptoStore()
    private val config = SpotifyClientConfig(buildClientId = clientId, store = store)
    private val auth = SpotifyAuthService(client, store, config, scope)
    val viewModel: SpotifyViewModel by lazy {
        if (signedIn) runBlocking { signIn() }
        SpotifyViewModel(
            auth = auth,
            api = SpotifyWebApi(client, auth, clockMs = steadyMs::get),
            localPlayer = LocalSpotifyPlayer(source),
            config = config,
            clockMs = steadyMs::get,
        )
    }

    private suspend fun signIn() {
        store.putString(SpotifyAuthService.KEY_ACCESS, "access")
        store.putString(SpotifyAuthService.KEY_REFRESH, "refresh")
        store.putString(SpotifyAuthService.KEY_EXPIRY, Long.MAX_VALUE.toString())
        store.putString(SpotifyAuthService.KEY_SCOPES, SpotifyAuthService.SCOPES.joinToString(" "))
        auth.refreshState()
    }

    private fun answer(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val key = "${request.method} ${request.url.encodedPath}"
        val sent = request.body?.let { Buffer().also(it::writeTo).readUtf8() }.orEmpty()
        asked += "$key $sent".trim()
        val (code, body) = answers[key] ?: when {
            request.method != "GET" || key.endsWith("currently-playing") -> NO_CONTENT to ""
            key.endsWith("/contains") -> {
                val uris = request.url.queryParameter("uris").orEmpty().split(",")
                OK to uris.joinToString(",", "[", "]") { "false" }
            }
            else -> OK to """{"items":[]}"""
        }
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("test")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()
    }

    fun close() = scope.cancel()

    private companion object {
        const val OK = 200
        const val NO_CONTENT = 204
    }
}
