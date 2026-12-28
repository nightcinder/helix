package com.onyxlens.helix.selkies

import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/** Path rules of Plugin-Selkies 0.1.0, enforced again inside the loopback proxy. */
internal object SelkiesProxyRoutes {
    private const val PAGE_ROOT = "/plugin-api/selkies/s/"
    private const val WS_PATH = "/plugin-ws/selkies/stream"
    private const val MAX_TARGET = 8 * 1024
    private const val MIN_PRINTABLE = 0x20
    private const val DELETE_CHAR = 0x7F
    private val SAFE_REST = Regex("^[A-Za-z0-9._~!$&'()*+,;=:@%/-]*$")
    private val ESCAPED_SLASH = Regex("%(2f|5c)", RegexOption.IGNORE_CASE)
    private val SOCKET_PATHS = setOf("websockets", "webrtc/signaling")

    fun pageRoot(token: String): String = "$PAGE_ROOT$token/"

    @Suppress("ReturnCount")
    fun isAllowedHttpPath(token: String, path: String): Boolean {
        val root = "$PAGE_ROOT$token"
        if (path == root || path == "$root/") return true
        if (!path.startsWith("$root/")) return false
        return isSafeRest(path.substring(root.length + 1))
    }

    /** True only for the plugin's two socket paths, with this session's token and a valid subpath. */
    @Suppress("ReturnCount")
    fun isAllowedWebSocketTarget(token: String, target: String): Boolean {
        if (!isSafeTarget(target)) return false
        val path = target.substringBefore('?')
        if (path != WS_PATH) return false
        val params = parseQuery(target.substringAfter('?', "")) ?: return false
        if (params["t"] != token) return false
        return params["p"] in SOCKET_PATHS
    }

    fun isSafeTarget(target: String): Boolean =
        target.length <= MAX_TARGET && target.startsWith("/") && !target.startsWith("//") &&
            target.none { it.code < MIN_PRINTABLE || it.code == DELETE_CHAR || it == ' ' || it == '\\' }

    @Suppress("ReturnCount")
    private fun isSafeRest(rest: String): Boolean {
        if (!SAFE_REST.matches(rest)) return false
        if (ESCAPED_SLASH.containsMatchIn(rest)) return false
        val decoded = runCatching {
            URLDecoder.decode(rest.replace("+", "%2B"), StandardCharsets.UTF_8.name())
        }.getOrNull() ?: return false
        if (decoded.contains('\\') || decoded.contains('\u0000')) return false
        val parts = decoded.split('/')
        if (parts.dropLast(1).any { it.isEmpty() || it == "." || it == ".." }) return false
        return parts.lastOrNull() != "." && parts.lastOrNull() != ".."
    }

    @Suppress("ReturnCount")
    private fun parseQuery(query: String): Map<String, String>? {
        if (query.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (pair in query.split('&')) {
            val key = decodeQueryPart(pair.substringBefore('=')) ?: return null
            val value = decodeQueryPart(pair.substringAfter('=', "")) ?: return null
            result[key] = value
        }
        return result
    }

    private fun decodeQueryPart(value: String): String? =
        runCatching { URLDecoder.decode(value, StandardCharsets.UTF_8.name()) }.getOrNull()
}
