package com.onyxlens.helix.api

import com.onyxlens.helix.core.api.SelkiesApi
import com.onyxlens.helix.core.api.SelkiesCloseResult
import com.onyxlens.helix.core.api.SelkiesLaunchResult
import com.onyxlens.helix.core.model.AuthError
import com.onyxlens.helix.core.model.TermixApiException
import com.onyxlens.helix.selkies.SelkiesTimeouts
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Low-level REST client for Plugin-Selkies 0.1.0 (`/plugin-api/selkies/...`).
 *
 * The shared client's interceptors add the Termix sign-in headers on this origin, and the same client routes the
 * request over tsnet off-LAN. `launch` and `close` are POSTs; the auth interceptor adds `X-Electron-App`.
 */
class SelkiesApiClient(
    private val client: OkHttpClient,
    private val baseUrlProvider: () -> String,
    private val json: Json = DefaultTermixJson,
    private val launchTimeoutMs: Long = SelkiesTimeouts.LAUNCH_MS,
    private val closeTimeoutMs: Long = SelkiesTimeouts.CLOSE_MS,
) : SelkiesApi {

    constructor(
        client: OkHttpClient,
        baseUrl: String,
    ) : this(client, { baseUrl })

    private val emptyJsonBody = "{}".toRequestBody("application/json; charset=utf-8".toMediaType())
    private val launchClient: OkHttpClient by lazy { timeoutClient(launchTimeoutMs) }
    private val closeClient: OkHttpClient by lazy { timeoutClient(closeTimeoutMs) }

    private fun timeoutClient(timeoutMs: Long): OkHttpClient =
        client.newBuilder()
            .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .writeTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .build()

    override suspend fun launch(hostId: Long): SelkiesLaunchResult {
        val request = postRequest("/plugin-api/selkies/launch/$hostId", emptyJsonBody)
        val body = send(request, launchClient)
        val result = decode(SelkiesLaunchResult.serializer(), body)
        if (!TOKEN.matches(result.token)) {
            throw TermixApiException.ParseError("Termix sent a desktop reply without a session token")
        }
        return result
    }

    override suspend fun close(token: String): SelkiesCloseResult {
        val encoded = URLEncoder.encode(token, StandardCharsets.UTF_8.name()).replace("+", "%20")
        val request = postRequest("/plugin-api/selkies/sessions/$encoded/close", emptyJsonBody)
        return decode(SelkiesCloseResult.serializer(), send(request, closeClient))
    }

    private fun postRequest(path: String, body: okhttp3.RequestBody): Request {
        val base = requireTermixBaseUrl(baseUrlProvider())
        val cleanPath = if (path.startsWith("/")) path else "/$path"
        return Request.Builder()
            .url("$base$cleanPath")
            .header("Accept", "application/json")
            .header("X-Electron-App", "true")
            .post(body)
            .build()
    }

    @Suppress("TooGenericExceptionCaught") // Every callback failure must resume the caller or the request hangs.
    private suspend fun send(request: Request, callClient: OkHttpClient): String =
        suspendCancellableCoroutine { continuation ->
            val call = callClient.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(termixNetworkError(e))
                }

                override fun onResponse(call: Call, response: Response) {
                    if (!continuation.isActive) {
                        response.close()
                        return
                    }
                    try {
                        response.use { resp ->
                            val body = resp.body.string()
                            val code = resp.code
                            val offOrigin = !onTermixOrigin(resp.request.url)
                            if (offOrigin || code == HTTP_UNAUTHORIZED || AuthError.isDataExpiredBody(body)) {
                                throw authFailure(if (offOrigin) HTTP_UNAUTHORIZED else code, body)
                            }
                            if (!resp.isSuccessful) throw termixHttpError(code, body)
                            continuation.resume(body)
                        }
                    } catch (e: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }
                }
            })
        }

    private fun onTermixOrigin(url: HttpUrl): Boolean {
        val base = runCatching { requireTermixBaseUrl(baseUrlProvider()).toHttpUrlOrNull() }.getOrNull() ?: return true
        return url.scheme == base.scheme && url.host == base.host && url.port == base.port
    }

    private fun authFailure(code: Int, body: String): TermixApiException =
        if (AuthError.isDataExpiredBody(body)) {
            TermixApiException.DataExpired(code = AuthError.CODE_DATA_EXPIRED, httpStatus = code)
        } else {
            TermixApiException.Unauthorized(
                message = "Unauthorized (HTTP $code)",
                httpStatus = code,
                responseBody = body,
            )
        }

    @Suppress("TooGenericExceptionCaught") // A reply of a strange shape fails in many ways.
    private fun <T> decode(serializer: kotlinx.serialization.KSerializer<T>, body: String): T {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) throw TermixApiException.ParseError("Empty desktop reply from Termix")
        return try {
            json.decodeFromString(serializer, trimmed)
        } catch (e: Exception) {
            throw TermixApiException.ParseError("Failed to decode desktop reply", e)
        }
    }

    private companion object {
        const val HTTP_UNAUTHORIZED = 401
        val TOKEN = Regex("^[A-Za-z0-9_-]{1,256}$")
    }
}
