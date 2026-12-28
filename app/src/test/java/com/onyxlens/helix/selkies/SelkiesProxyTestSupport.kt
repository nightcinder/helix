package com.onyxlens.helix.selkies

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket

@Suppress("SwallowedException") // A timeout while reading to EOF is treated as end of response.
internal fun httpRequest(socket: Socket, request: String, closeAfter: Boolean = true): String {
    val out = socket.getOutputStream()
    out.write(request.toByteArray(Charsets.ISO_8859_1))
    out.flush()
    if (closeAfter) socket.shutdownOutput()
    val input = socket.getInputStream()
    val bytes = ByteArrayOutputStream()
    val buf = ByteArray(4096)
    while (true) {
        val read = try {
            input.read(buf)
        } catch (e: java.net.SocketTimeoutException) {
            -1
        }
        if (read < 0) break
        bytes.write(buf, 0, read)
    }
    return bytes.toString(Charsets.UTF_8.name())
}

@Suppress("LoopWithTooManyJumpStatements") // EOF and the blank line are the two header loop exits.
internal fun readHttpHeaders(input: InputStream): String {
    val out = ByteArrayOutputStream()
    while (true) {
        val b = input.read()
        if (b < 0) break
        out.write(b)
        val text = out.toString(Charsets.ISO_8859_1.name())
        if (text.endsWith("\r\n\r\n")) break
    }
    return out.toString(Charsets.ISO_8859_1.name())
}

internal fun writeMaskedFrame(output: OutputStream, opcode: Int, payload: ByteArray) {
    val mask = byteArrayOf(0x12, 0x34, 0x56, 0x78)
    val out = ByteArrayOutputStream()
    out.write(0x80 or opcode)
    if (payload.size <= 125) {
        out.write(0x80 or payload.size)
    } else {
        out.write(0x80 or 126)
        out.write(payload.size ushr 8)
        out.write(payload.size and 0xFF)
    }
    out.write(mask)
    for (i in payload.indices) out.write((payload[i].toInt() xor mask[i and 3].toInt()) and 0xFF)
    output.write(out.toByteArray())
    output.flush()
}

internal fun readServerFrame(input: InputStream): WebSocketFrame {
    val first = input.read()
    val second = input.read()
    val opcode = first and 0x0F
    val length = second and 0x7F
    require(length < 126) { "test reader supports short frames only" }
    val payload = ByteArray(length)
    var offset = 0
    while (offset < length) {
        val read = input.read(payload, offset, length - offset)
        if (read < 0) error("truncated server frame")
        offset += read
    }
    return WebSocketFrame(first and 0x80 != 0, opcode, payload)
}
