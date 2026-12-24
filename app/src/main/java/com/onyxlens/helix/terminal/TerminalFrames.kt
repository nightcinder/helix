package com.onyxlens.helix.terminal

import com.onyxlens.helix.core.model.TerminalSessionConfig
import com.onyxlens.helix.core.model.TerminalSize
import com.onyxlens.helix.core.model.TerminalTarget
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** The frames of a Termix terminal WebSocket: what Helix sends, and how it reads what comes back. */

internal fun plainFrame(type: String): JsonObject = buildJsonObject { put("type", type) }

internal fun inputFrame(data: String): JsonObject = buildJsonObject {
    put("type", "input")
    put("data", data)
}

internal fun resizeFrame(size: TerminalSize): JsonObject = buildJsonObject {
    put("type", "resize")
    put("cols", size.cols)
    put("rows", size.rows)
    putJsonObject("data") {
        put("cols", size.cols)
        put("rows", size.rows)
    }
}

internal fun attachTmuxFrame(session: String): JsonObject = buildJsonObject {
    put("type", "tmux_attach")
    put("session", session)
    putJsonObject("data") {
        put("session", session)
    }
}

internal fun detachTmuxFrame(): JsonObject = buildJsonObject {
    put("type", "tmux_detach")
    putJsonObject("data") {}
}

internal fun attachSessionFrame(sessionId: String, size: TerminalSize): JsonObject = buildJsonObject {
    put("type", "attachSession")
    put("sessionId", sessionId)
    putJsonObject("data") {
        put("sessionId", sessionId)
        put("cols", size.cols)
        put("rows", size.rows)
    }
}

internal fun buildHandshakeJson(config: TerminalSessionConfig, json: Json): String {
    val cols = config.size.cols.coerceAtLeast(1)
    val rows = config.size.rows.coerceAtLeast(1)

    val root = when (val target = config.target) {
        is TerminalTarget.SshHost -> buildJsonObject {
            put("type", "connectToHost")
            putJsonObject("data") {
                putJsonObject("hostConfig") {
                    put("id", target.hostId)
                    if (target.hostName.isNotBlank()) put("name", target.hostName)
                    config.hostIp?.takeIf { it.isNotBlank() }?.let { put("ip", it) }
                    put("port", config.hostPort)
                    config.hostUsername?.takeIf { it.isNotBlank() }?.let { put("username", it) }
                }
                put("cols", cols)
                put("rows", rows)
                target.initialPath?.takeIf { it.isNotBlank() }?.let { put("initialPath", it) }
                target.executeCommand?.takeIf { it.isNotBlank() }?.let { put("executeCommand", it) }
                target.tmuxSession?.takeIf { it.isNotBlank() }?.let { put("tmuxAttachSession", it) }
            }
        }

        is TerminalTarget.DockerConsole -> buildJsonObject {
            put("type", "connect")
            putJsonObject("data") {
                putJsonObject("hostConfig") {
                    put("id", target.hostId)
                    if (target.hostName.isNotBlank()) put("name", target.hostName)
                }
                put("containerId", target.containerId)
                // Termix refuses a path here ("Invalid shell"): it knows bash, sh, ash and zsh by name.
                put("shell", target.shell.substringAfterLast('/').ifBlank { "sh" })
                put("cols", cols)
                put("rows", rows)
            }
        }
    }
    return json.encodeToString(JsonObject.serializer(), root)
}

internal fun extractOutputData(obj: JsonObject): String {
    val dataField = obj["data"]
    return when (dataField) {
        is JsonPrimitive -> dataField.contentOrNull.orEmpty()
        is JsonObject -> dataField["data"]?.jsonPrimitive?.contentOrNull
            ?: dataField["output"]?.jsonPrimitive?.contentOrNull
            ?: dataField.toString()
        else -> obj["output"]?.jsonPrimitive?.contentOrNull.orEmpty()
    }
}
