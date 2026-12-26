package com.onyxlens.helix.auth

import com.onyxlens.helix.core.model.AuthError
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

fun interface DataExpiredListener {
    fun onDataExpired()
}

/**
 * Adds `Authorization: Bearer <jwt>` and (on mutating calls) `X-Electron-App: true` for Termix requests: those with
 * the scheme, host and port of the configured Termix address.
 * A cleartext `http://` Termix address gets no request at all, so that the sign-in never goes over the network
 * unencrypted.
 * On `401 DATA_EXPIRED` notifies [listener] (to trigger DEK re-unlock); the response is returned unchanged so
 * callers can map it to `TermixApiException.DataExpired`.
 */
class TermixAuthInterceptor(
    private val session: TermixSessionStore,
    private val termixBaseUrl: () -> String = { session.config().termixBaseUrl },
    @Volatile var listener: DataExpiredListener? = null,
    // Only for tests, whose fake servers speak plain HTTP.
    private val allowCleartext: (String) -> Boolean = { false },
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!request.url.hasOriginOf(termixBaseUrl())) return chain.proceed(request)
        if (!request.url.isHttps && !allowCleartext(request.url.host)) throw CleartextRefusedException()

        val builder = request.newBuilder()
        session.jwt()?.let { builder.header("Authorization", "Bearer $it") }
        if (request.method in MUTATING) builder.header("X-Electron-App", "true")

        val response = chain.proceed(builder.build())
        if (response.code == 401) {
            val body = runCatching { response.peekBody(PEEK_BYTES).string() }.getOrNull()
            if (AuthError.isDataExpiredBody(body)) listener?.onDataExpired()
        }
        return response
    }

    /** OkHttp has already turned `ws://` and `wss://` requests into `http://` and `https://`. */
    private fun HttpUrl.hasOriginOf(base: String): Boolean {
        val origin = base.trim().toHttpUrlOrNull() ?: return false
        return scheme == origin.scheme && host == origin.host && port == origin.port
    }

    internal companion object {
        private val MUTATING = setOf("POST", "PUT", "DELETE", "PATCH")
        private const val PEEK_BYTES = 8192L
        const val CLEARTEXT_REFUSED =
            "Helix does not send your sign-in over http://. Change the Termix address to https://."
    }
}

/** Its own type, so that what the user reads stays these words and not the text for a failed connection. */
internal class CleartextRefusedException : IOException(TermixAuthInterceptor.CLEARTEXT_REFUSED)

internal fun String.toHostOrSelf(): String =
    runCatching { java.net.URI(this).host }.getOrNull() ?: this
