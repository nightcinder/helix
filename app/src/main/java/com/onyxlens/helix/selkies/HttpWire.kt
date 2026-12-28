package com.onyxlens.helix.selkies

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** One parsed HTTP/1.1 request from the WebView to [SelkiesLocalProxy]. */
internal data class LocalHttpRequest(
    val method: String,
    val target: String,
    val headers: Map<String, String>,
    val body: ByteArray,
) {
    val path: String get() = target.substringBefore('?')

    fun header(name: String): String? = headers[name.lowercase()]
}

/** Minimal HTTP/1.1 wire codec for the loopback proxy: nothing here is exposed beyond 127.0.0.1. */
internal object HttpWire {
    private const val MAX_LINE = 16 * 1024
    private const val MAX_HEADERS = 128
    private const val MAX_BODY = 32 * 1024 * 1024

    @Suppress("ReturnCount") // A blank leading line and EOF both end a request cleanly.
    fun readRequest(input: InputStream): LocalHttpRequest? {
        val requestLine = readLine(input) ?: return null
        if (requestLine.isBlank()) return readLine(input)?.let { first ->
            parseRequest(first, input)
        }
        return parseRequest(requestLine, input)
    }

    @Suppress("ThrowsCount") // Each malformed request line gets its own clear IOException.
    private fun parseRequest(requestLine: String, input: InputStream): LocalHttpRequest {
        val parts = requestLine.split(' ', limit = 3)
        if (parts.size < 2) throw IOException("Malformed request line")
        val method = parts[0].uppercase()
        val target = parts[1]
        val headers = LinkedHashMap<String, String>()
        var count = 0
        while (true) {
            val line = readLine(input) ?: throw EOFException("Truncated headers")
            if (line.isEmpty()) break
            if (++count > MAX_HEADERS) throw IOException("Too many headers")
            val colon = line.indexOf(':')
            if (colon <= 0) throw IOException("Malformed header")
            val name = line.substring(0, colon).trim().lowercase()
            val value = line.substring(colon + 1).trim()
            val old = headers[name]
            headers[name] = if (old == null) value else "$old, $value"
        }
        val body = readBody(input, headers)
        return LocalHttpRequest(method, target, headers, body)
    }

    @Suppress("ReturnCount")
    private fun readBody(input: InputStream, headers: Map<String, String>): ByteArray {
        if (headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true) {
            return readChunked(input)
        }
        val length = headers["content-length"]?.trim()?.toLongOrNull() ?: 0L
        if (length <= 0L) return ByteArray(0)
        if (length > MAX_BODY) throw IOException("Request body too large")
        val target = ByteArray(length.toInt())
        readFully(input, target)
        return target
    }

    @Suppress("ThrowsCount") // Each malformed chunk size gets its own clear IOException.
    private fun readChunked(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val sizeLine = readLine(input) ?: throw EOFException("Truncated chunked body")
            val size = sizeLine.substringBefore(';').trim().toIntOrNull(16)
                ?: throw IOException("Malformed chunk size")
            if (size == 0) {
                while (true) {
                    val trailer = readLine(input) ?: return out.toByteArray()
                    if (trailer.isEmpty()) return out.toByteArray()
                }
            }
            if (size < 0 || out.size() + size > MAX_BODY) throw IOException("Chunked body too large")
            val chunk = ByteArray(size)
            readFully(input, chunk)
            out.write(chunk)
            readLine(input)
        }
    }

    @Suppress("StringShouldBeRawString") // HTTP header lines need explicit CRLF escapes.
    fun writeResponse(
        output: OutputStream,
        code: Int,
        message: String,
        headers: Map<String, String>,
        body: ByteArray,
    ) {
        val builder = StringBuilder("HTTP/1.1 $code ${cleanHeader(message.ifBlank { "OK" })}\r\n")
        for ((name, value) in headers) {
            if (name.lowercase() in SKIP_RESPONSE_HEADERS) continue
            builder.append("$name: ${cleanHeader(value)}\r\n")
        }
        builder.append("Content-Length: ${body.size}\r\nConnection: close\r\n\r\n")
        output.write(builder.toString().toByteArray(Charsets.ISO_8859_1))
        if (body.isNotEmpty()) output.write(body)
        output.flush()
    }

    fun writeText(output: OutputStream, code: Int, message: String, text: String) {
        writeResponse(
            output = output,
            code = code,
            message = message,
            headers = mapOf("content-type" to "text/plain; charset=utf-8"),
            body = text.toByteArray(Charsets.UTF_8),
        )
    }

    fun writeWebSocketUpgrade(output: OutputStream, accept: String, protocol: String?) {
        val builder = StringBuilder("HTTP/1.1 101 Switching Protocols\r\n")
            .append("Upgrade: websocket\r\n")
            .append("Connection: Upgrade\r\n")
            .append("Sec-WebSocket-Accept: $accept\r\n")
        if (!protocol.isNullOrBlank()) builder.append("Sec-WebSocket-Protocol: ${cleanHeader(protocol)}\r\n")
        builder.append("\r\n")
        output.write(builder.toString().toByteArray(Charsets.ISO_8859_1))
        output.flush()
    }

    fun isWebSocketUpgrade(request: LocalHttpRequest): Boolean =
        request.header("upgrade")?.equals("websocket", ignoreCase = true) == true

    private fun cleanHeader(value: String): String =
        value.replace("\r", " ").replace("\n", " ")

    @Suppress("LoopWithTooManyJumpStatements") // EOF, line end and length checks live in one byte loop.
    private fun readLine(input: InputStream): String? {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) {
                if (buf.size() == 0) return null
                break
            }
            if (b == '\n'.code) break
            if (buf.size() >= MAX_LINE) throw IOException("Line too long")
            buf.write(b)
        }
        val line = buf.toString(Charsets.ISO_8859_1.name())
        return if (line.endsWith("\r")) line.dropLast(1) else line
    }

    private fun readFully(input: InputStream, target: ByteArray) {
        var offset = 0
        while (offset < target.size) {
            val read = input.read(target, offset, target.size - offset)
            if (read < 0) throw EOFException("Truncated body")
            offset += read
        }
    }

    private val SKIP_RESPONSE_HEADERS = setOf(
        "connection",
        "keep-alive",
        "proxy-authenticate",
        "proxy-authorization",
        "te",
        "trailer",
        "transfer-encoding",
        "upgrade",
        "content-length",
    )
}
