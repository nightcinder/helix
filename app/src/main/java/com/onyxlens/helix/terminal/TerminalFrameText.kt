package com.onyxlens.helix.terminal

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** The words and ids inside a frame. Termix puts them at the top or inside `data`. */

private fun JsonObject.inData(key: String): String? =
    (get("data") as? JsonObject)?.get(key)?.jsonPrimitive?.contentOrNull

internal fun frameMessage(obj: JsonObject): String? =
    obj["message"]?.jsonPrimitive?.contentOrNull ?: obj.inData("message")

internal fun frameSessionId(obj: JsonObject): String? =
    obj["sessionId"]?.jsonPrimitive?.contentOrNull ?: obj.inData("sessionId")

internal fun frameErrorText(obj: JsonObject): String? =
    obj["message"]?.jsonPrimitive?.contentOrNull
        ?: obj["error"]?.jsonPrimitive?.contentOrNull
        ?: (obj["data"] as? JsonPrimitive)?.contentOrNull
        ?: obj.inData("message")

internal fun frameErrorCode(obj: JsonObject): String? =
    obj["code"]?.jsonPrimitive?.contentOrNull ?: obj.inData("code")
