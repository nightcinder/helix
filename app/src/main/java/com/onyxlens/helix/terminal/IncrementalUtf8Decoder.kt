package com.onyxlens.helix.terminal

/**
 * Stateful incremental UTF-8 decoder that preserves incomplete multi-byte sequences across
 * packet/frame boundaries without emitting spurious replacement characters.
 */
class IncrementalUtf8Decoder {
    private var codePoint: Int = 0
    private var bytesNeeded: Int = 0
    private var bytesSeen: Int = 0
    private var lowerBoundary: Int = CONT_MIN
    private var upperBoundary: Int = CONT_MAX

    fun reset() {
        codePoint = 0
        bytesNeeded = 0
        bytesSeen = 0
        lowerBoundary = CONT_MIN
        upperBoundary = CONT_MAX
    }

    fun decode(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset): String {
        val end = (offset + length).coerceAtMost(bytes.size)
        if (offset < 0 || length <= 0 || offset >= end) return ""

        val out = StringBuilder(end - offset)
        var i = offset
        while (i < end) {
            val b = bytes[i].toInt() and BYTE_MASK
            if (bytesNeeded == 0) {
                processLeadByte(b, out)
                i++
            } else if (processContinuationByte(b, out)) {
                i++
            }
        }
        return out.toString()
    }

    private fun processLeadByte(b: Int, out: StringBuilder) {
        when {
            b <= ASCII_MAX -> out.append(b.toChar())
            b in LEAD_2_MIN..LEAD_2_MAX -> {
                bytesNeeded = 1
                codePoint = b and MASK_2_BYTE
            }
            b in LEAD_3_MIN..LEAD_3_MAX -> {
                bytesNeeded = 2
                codePoint = b and MASK_3_BYTE
                if (b == LEAD_3_OVERLONG) lowerBoundary = LEAD_3_OVERLONG_MIN_CONT
                if (b == LEAD_3_SURROGATE) upperBoundary = LEAD_3_SURROGATE_MAX_CONT
            }
            b in LEAD_4_MIN..LEAD_4_MAX -> {
                bytesNeeded = CONT_BYTES_4
                codePoint = b and MASK_4_BYTE
                if (b == LEAD_4_OVERLONG) lowerBoundary = LEAD_4_OVERLONG_MIN_CONT
                if (b == LEAD_4_UPPER) upperBoundary = LEAD_4_UPPER_MAX_CONT
            }
            else -> out.append(REPLACEMENT_CHAR)
        }
    }

    /** Returns true if [b] was consumed; false if invalid and must be re-processed as a lead byte. */
    private fun processContinuationByte(b: Int, out: StringBuilder): Boolean {
        if (b !in lowerBoundary..upperBoundary) {
            reset()
            out.append(REPLACEMENT_CHAR)
            return false
        }
        lowerBoundary = CONT_MIN
        upperBoundary = CONT_MAX
        codePoint = (codePoint shl CONT_SHIFT) or (b and CONT_VALUE_MASK)
        bytesSeen++
        if (bytesSeen == bytesNeeded) {
            val cp = codePoint
            reset()
            appendCodePoint(out, cp)
        }
        return true
    }

    private fun appendCodePoint(out: StringBuilder, cp: Int) {
        if (cp <= BMP_MAX) {
            out.append(cp.toChar())
        } else {
            val adjusted = cp - SUPPLEMENTAL_BASE
            out.append((HIGH_SURROGATE_BASE + (adjusted ushr SURROGATE_SHIFT)).toChar())
            out.append((LOW_SURROGATE_BASE + (adjusted and LOW_SURROGATE_MASK)).toChar())
        }
    }

    private companion object {
        const val BYTE_MASK = 0xFF
        const val ASCII_MAX = 0x7F
        const val CONT_MIN = 0x80
        const val CONT_MAX = 0xBF
        const val CONT_SHIFT = 6
        const val CONT_VALUE_MASK = 0x3F
        const val CONT_BYTES_4 = 3
        const val LEAD_2_MIN = 0xC2
        const val LEAD_2_MAX = 0xDF
        const val MASK_2_BYTE = 0x1F
        const val LEAD_3_MIN = 0xE0
        const val LEAD_3_MAX = 0xEF
        const val MASK_3_BYTE = 0x0F
        const val LEAD_3_OVERLONG = 0xE0
        const val LEAD_3_OVERLONG_MIN_CONT = 0xA0
        const val LEAD_3_SURROGATE = 0xED
        const val LEAD_3_SURROGATE_MAX_CONT = 0x9F
        const val LEAD_4_MIN = 0xF0
        const val LEAD_4_MAX = 0xF4
        const val MASK_4_BYTE = 0x07
        const val LEAD_4_OVERLONG = 0xF0
        const val LEAD_4_OVERLONG_MIN_CONT = 0x90
        const val LEAD_4_UPPER = 0xF4
        const val LEAD_4_UPPER_MAX_CONT = 0x8F
        const val BMP_MAX = 0xFFFF
        const val SUPPLEMENTAL_BASE = 0x10000
        const val HIGH_SURROGATE_BASE = 0xD800
        const val LOW_SURROGATE_BASE = 0xDC00
        const val SURROGATE_SHIFT = 10
        const val LOW_SURROGATE_MASK = 0x3FF
        const val REPLACEMENT_CHAR = '\uFFFD'
    }
}
