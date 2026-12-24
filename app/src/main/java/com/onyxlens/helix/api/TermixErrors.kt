package com.onyxlens.helix.api

import com.onyxlens.helix.core.model.TermixApiException
import com.onyxlens.helix.tailnet.HomeRouteUnavailableException
import kotlinx.serialization.json.JsonArray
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
    is HomeRouteUnavailableException -> e.message
    // A socket that times out, and OkHttp's limit for a whole call.
    is InterruptedIOException -> "Termix did not answer in time"
    is ConnectException, is NoRouteToHostException, is UnknownHostException -> "Could not reach Termix"
    is SSLException -> "Could not make a secure connection to Termix"
    else -> null
} ?: "The connection to Termix failed"

internal fun termixNetworkError(e: IOException): TermixApiException.NetworkError =
    TermixApiException.NetworkError(message = termixNetworkMessage(e), cause = e)

/** Termix puts the reason in `error`; the connect calls put it in `message`. */
internal fun Map<String, JsonElement>.reason(): String? = text("error") ?: text("message")

/**
 * What a connect waits for when it is not done: a code or a sign-in in the browser. Such a reply has status 200 and
 * neither `success` nor `status`, and its session cannot be used.
 */
internal fun Map<String, JsonElement>.waitsForUser(): String? =
    listOf("requires_totp", "requires_browser_sign_in")
        .firstOrNull { (this[it] as? JsonPrimitive)?.booleanOrNull == true }

internal const val WAITS_FOR_USER = "the host asks for a code or a sign-in, which Helix cannot answer"

/**
 * True when a failed SSH connect did not get as far as the login, so trying again by itself does no harm. A refused
 * login must not be repeated without the user: hosts ban an address after a few.
 */
internal fun TermixApiException.failedBeforeLogin(): Boolean = when (this) {
    is TermixApiException.HttpError -> httpStatus in GATEWAY_ERRORS || hostWasOutOfReach()
    // Termix may well have logged in and answered something else.
    is TermixApiException.ParseError -> false
    else -> true
}

/** Plugin-Docker 1.5.0, `classifyConnectError`: the log of a failed connect names the stage it failed at. */
private fun TermixApiException.HttpError.hostWasOutOfReach(): Boolean {
    val reply = replyObject(responseBody.orEmpty()).orEmpty()
    val stages = (reply["connectionLogs"] as? JsonArray).orEmpty()
        .mapNotNull { it as? JsonObject }
        .filter { it.text("type") == "error" }
        .map { it.text("stage") }
    return stages.any { it == "dns" || it == "tcp" } || OUT_OF_REACH.any { it in reply.reason().orEmpty() }
}

private val GATEWAY_ERRORS = 502..504

/** Errors of Node and ssh2 that Termix files under another stage. */
private val OUT_OF_REACH = listOf("EHOSTUNREACH", "ENETUNREACH", "EHOSTDOWN", "Timed out while waiting for handshake")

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
