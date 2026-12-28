package com.onyxlens.helix.selkies

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Base64

/** One WebSocket frame. Text/binary payloads are the whole message after reassembly; control frames stay small. */
internal data class WebSocketFrame(
    val fin: Boolean,
    val opcode: Int,
    val payload: ByteArray,
)

/** RFC 6455 framing for the loopback WebSocket side of [SelkiesLocalProxy]. */
@Suppress("MagicNumber") // RFC 6455 bit masks and payload length markers are protocol literals.
internal object WebSocketFrames {
    const val OP_CONTINUATION = 0x0
    const val OP_TEXT = 0x1
    const val OP_BINARY = 0x2
    const val OP_CLOSE = 0x8
    const val OP_PING = 0x9
    const val OP_PONG = 0xA
    private const val MAX_FRAME_BYTES = 16 * 1024 * 1024

    /** Reads one frame from a client socket (masked), or null on clean EOF before the first byte. */
    @Suppress("ThrowsCount") // Each malformed frame is refused with its own IOException.
    fun readClientFrame(input: InputStream): WebSocketFrame? {
        val first = input.read()
        if (first < 0) return null
        val second = input.read()
        if (second < 0) throw EOFException("Truncated WebSocket frame")
        val fin = first and 0x80 != 0
        val opcode = first and 0x0F
        val masked = second and 0x80 != 0
        if (!masked) throw IOException("Client WebSocket frame is not masked")
        val marker = second and 0x7F
        val length: Long = when (marker) {
            in 0..125 -> marker.toLong()
            126 -> {
                val b0 = input.read()
                val b1 = input.read()
                if (b0 < 0 || b1 < 0) throw EOFException("Truncated WebSocket length")
                ((b0 shl 8) or b1).toLong()
            }
            else -> {
                var value = 0L
                repeat(8) {
                    val b = input.read()
                    if (b < 0) throw EOFException("Truncated WebSocket length")
                    value = (value shl 8) or b.toLong()
                }
                value
            }
        }
        if (length < 0 || length > MAX_FRAME_BYTES) throw IOException("WebSocket frame too large")
        val mask = ByteArray(4)
        readFully(input, mask)
        val payload = ByteArray(length.toInt())
        readFully(input, payload)
        for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
        return WebSocketFrame(fin, opcode, payload)
    }

    /** Writes one unmasked server frame. Caller synchronises writes to [output]. */
    fun writeServerFrame(output: OutputStream, opcode: Int, payload: ByteArray, fin: Boolean = true) {
        val out = ByteArrayOutputStream(payload.size + 10)
        out.write((if (fin) 0x80 else 0) or (opcode and 0x0F))
        val length = payload.size
        when {
            length <= 125 -> out.write(length)
            length <= 0xFFFF -> {
                out.write(126)
                out.write((length ushr 8) and 0xFF)
                out.write(length and 0xFF)
            }
            else -> {
                out.write(127)
                for (shift in 56 downTo 0 step 8) out.write(((length.toLong() ushr shift) and 0xFF).toInt())
            }
        }
        out.write(payload)
        output.write(out.toByteArray())
        output.flush()
    }

    fun acceptKey(key: String): String {
        val digest = MessageDigest.getInstance("SHA-1")
            .digest((key.trim() + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(Charsets.US_ASCII))
        return Base64.getEncoder().encodeToString(digest)
    }

    /** True for opcodes that carry a data message (text, binary or a continuation of one). */
    fun isData(opcode: Int): Boolean = opcode == OP_CONTINUATION || opcode == OP_TEXT || opcode == OP_BINARY

    private fun readFully(input: InputStream, target: ByteArray) {
        var offset = 0
        while (offset < target.size) {
            val read = input.read(target, offset, target.size - offset)
            if (read < 0) throw EOFException("Truncated WebSocket frame")
            offset += read
        }
    }
}
