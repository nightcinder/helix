package com.onyxlens.helix.selkies

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class WebSocketFramesTest {
    @Test
    fun acceptKey_matchesRfcExample() {
        assertEquals("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=", WebSocketFrames.acceptKey("dGhlIHNhbXBsZSBub25jZQ=="))
    }

    @Test
    fun readClientFrame_unmasksTextFrame() {
        val mask = byteArrayOf(0x37, 0xfa.toByte(), 0x21, 0x3d)
        val text = "Hello".toByteArray()
        val masked = ByteArray(text.size) { i -> (text[i].toInt() xor mask[i and 3].toInt()).toByte() }
        val bytes = byteArrayOf(0x81.toByte(), (0x80 or text.size).toByte()) + mask + masked
        val frame = WebSocketFrames.readClientFrame(ByteArrayInputStream(bytes))!!
        assertTrue(frame.fin)
        assertEquals(WebSocketFrames.OP_TEXT, frame.opcode)
        assertArrayEquals(text, frame.payload)
    }

    @Test
    fun readClientFrame_handlesExtendedLengthAndContinuation() {
        val payload = ByteArray(300) { it.toByte() }
        val mask = byteArrayOf(1, 2, 3, 4)
        val masked = ByteArray(payload.size) { i -> (payload[i].toInt() xor mask[i and 3].toInt()).toByte() }
        val out = ByteArrayOutputStream()
        out.write(0x00)
        out.write(0x80 or 126)
        out.write(300 ushr 8)
        out.write(300 and 0xFF)
        out.write(mask)
        out.write(masked)
        val frame = WebSocketFrames.readClientFrame(ByteArrayInputStream(out.toByteArray()))!!
        assertFalse(frame.fin)
        assertEquals(WebSocketFrames.OP_CONTINUATION, frame.opcode)
        assertArrayEquals(payload, frame.payload)
    }

    @Test
    fun readClientFrame_rejectsUnmaskedClientFrame() {
        val bytes = byteArrayOf(0x81.toByte(), 1, 0x41)
        try {
            WebSocketFrames.readClientFrame(ByteArrayInputStream(bytes))
            fail("expected IOException")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("not masked"))
        }
    }

    @Test
    fun writeServerFrame_encodesTextBinaryAndLongPayloads() {
        val out = ByteArrayOutputStream()
        WebSocketFrames.writeServerFrame(out, WebSocketFrames.OP_TEXT, "hi".toByteArray())
        assertArrayEquals(byteArrayOf(0x81.toByte(), 2, 'h'.code.toByte(), 'i'.code.toByte()), out.toByteArray())

        val binary = ByteArrayOutputStream()
        val payload = ByteArray(200) { 7 }
        WebSocketFrames.writeServerFrame(binary, WebSocketFrames.OP_BINARY, payload)
        val encoded = binary.toByteArray()
        assertEquals(0x82.toByte(), encoded[0])
        assertEquals(126, encoded[1].toInt() and 0xFF)
        assertEquals(200, ((encoded[2].toInt() and 0xFF) shl 8) or (encoded[3].toInt() and 0xFF))
        assertEquals(4 + 200, encoded.size)
    }
}
