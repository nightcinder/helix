package com.onyxlens.helix.api

import com.onyxlens.helix.core.model.TermixApiException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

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
