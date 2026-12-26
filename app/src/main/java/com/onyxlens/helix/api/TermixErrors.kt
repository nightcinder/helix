package com.onyxlens.helix.api

import com.onyxlens.helix.auth.CleartextRefusedException
import com.onyxlens.helix.core.model.TermixApiException
import com.onyxlens.helix.tailnet.HomeRouteUnavailableException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/*
 * What went wrong, in words for the person who reads it: no address and no JSON. The reply itself stays in
 * `responseBody` or `cause`.
 */

internal fun termixHttpError(status: Int, body: String): TermixApiException.HttpError {
    val reply = replyObject(body)
    return TermixApiException.HttpError(
        httpStatus = status,
        errorCode = reply?.text("code"),
        responseBody = body,
        message = reply?.reason() ?: "Termix answered with HTTP $status",
    )
}

/**
 * Only Helix's own words are shown. OkHttp and Android put the address in many of theirs, so none of those is, also
 * not one that is not known here.
 */
internal fun termixNetworkMessage(e: Throwable): String = when (e) {
    is HomeRouteUnavailableException, is CleartextRefusedException -> e.message
    // A socket that times out, and OkHttp's limit for a whole call.
    is InterruptedIOException -> "Termix did not answer in time"
    is ConnectException, is NoRouteToHostException, is UnknownHostException -> "Could not reach Termix"
    is SSLException -> "Could not make a secure connection to Termix"
    else -> null
} ?: "The connection to Termix failed"

internal fun termixNetworkError(e: IOException, neverSent: Boolean = false): TermixApiException.NetworkError =
    TermixApiException.NetworkError(
        message = termixNetworkMessage(e),
        cause = e,
        neverSent = neverSent || e is CleartextRefusedException,
    )

/**
 * Whether an SSH connect that failed can have been a login on the host, which must not be repeated without the user.
 * Plugin-Docker 1.5.0 answers 403 and 404 before it tries the host. `connectionLogs` in a reply show that it is from
 * the plugin and not from Termix itself or a proxy. What is not known to be harmless counts as a login.
 */
internal fun Throwable.mayHaveLoggedIn(): Boolean = when (this) {
    is TermixApiException.NetworkError -> !neverSent
    is TermixApiException.HttpError -> when {
        httpStatus in BEFORE_THE_LOGIN -> false
        hasConnectionLogs(responseBody) ->
            !HOST_NOT_REACHED.containsMatchIn(replyObject(responseBody.orEmpty())?.reason().orEmpty())
        else -> httpStatus !in NOT_DELIVERED
    }
    is TermixApiException.Unauthorized -> hasConnectionLogs(responseBody)
    is TermixApiException.DataExpired, is TermixApiException.NotConfigured -> false
    else -> true
}

private fun hasConnectionLogs(body: String?): Boolean = "connectionLogs" in replyObject(body.orEmpty()).orEmpty()

private val BEFORE_THE_LOGIN = setOf(403, 404)

/**
 * Node's words for a connection to the host that did not open, as when it restarts. Without "connect" the last ones can
 * also be about a connection that was open. ssh2's "Timed out while waiting for handshake" can come after a login.
 */
private val HOST_NOT_REACHED =
    Regex("getaddrinfo|ENOTFOUND|ECONNREFUSED|connect E(HOSTUNREACH|NETUNREACH|HOSTDOWN|TIMEDOUT)")

/**
 * What a proxy says when Termix is down or it takes no more requests; 521 to 523, 525, 526 and 530 are from Cloudflare.
 * A proxy that waited too long (504, 524) is not here, because Termix may have gone on.
 */
private val NOT_DELIVERED = setOf(429, 502, 503, 521, 522, 523, 525, 526, 530)

/** What a connect waits for when it is not done. That reply has status 200 and neither `success` nor `status`. */
internal fun Map<String, JsonElement>.waitsForUser(): String? =
    listOf("requires_totp", "requires_browser_sign_in")
        .firstOrNull { (this[it] as? JsonPrimitive)?.booleanOrNull == true }

/** Termix puts the reason in `error`; the connect calls put it in `message`. */
internal fun Map<String, JsonElement>.reason(): String? = text("error") ?: text("message")

/**
 * Termix no longer has the SSH session this call named: it restarted, or the connection to the host dropped.
 * Only whole replies count, because the output of a failed command can hold the same words.
 */
internal fun TermixApiException.isStaleSessionError(): Boolean {
    val body = (this as? TermixApiException.HttpError)?.responseBody ?: return false
    val reply = replyObject(body).orEmpty()
    val disconnected = (reply["disconnected"] as? JsonPrimitive)?.booleanOrNull == true
    return disconnected || reply.reason() in LOST_SESSION
}

/** Plugin-Docker 1.5.0 and Plugin-File-Manager 1.5.0. The file manager has different words in different calls. */
private val LOST_SESSION = setOf(
    "SSH session not found or not connected",
    "SSH connection not established",
    "SSH session not connected",
    "SSH session disconnected",
    // From the SSH library, when the connection drops during the call and before the command is sent. Reading and
    // saving a file put their own words in front.
    "Not connected",
    "Cannot check file size: Not connected",
    "Command failed: Not connected",
    "Write failed: Not connected",
)

private fun replyObject(body: String): JsonObject? =
    runCatching<JsonElement> { DefaultTermixJson.parseToJsonElement(body) }.getOrNull() as? JsonObject

private fun Map<String, JsonElement>.text(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
