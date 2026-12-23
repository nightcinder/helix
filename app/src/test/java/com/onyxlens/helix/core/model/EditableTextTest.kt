package com.onyxlens.helix.core.model

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Test

class EditableTextTest {

    private fun file(content: String, encoding: String = "utf8", cut: Boolean = false) =
        SftpFileContent(path = "/a", content = content, encoding = encoding, isTruncated = cut).editable()

    @Test
    fun plainText_canBeSaved_alsoWithAccents() {
        assertEquals(EditableText("caf\u00e9 = 1\n"), file("caf\u00e9 = 1\n"))
        assertEquals(EditableText(""), file(""))
    }

    @Test
    fun whatASaveWouldDamage_isLocked() {
        val encoded = Base64.getEncoder().encodeToString("\u001b[32mok".toByteArray())
        assertEquals(EditableText("\u001b[32mok", TextLock.NOT_TEXT), file(encoded, encoding = "base64"))
        assertEquals(TextLock.NOT_TEXT, file("caf\uFFFD").lock)
        assertEquals(TextLock.CUT_SHORT, file("start", cut = true).lock)
    }

    @Test
    fun composeFile_isLockedTheSameWay() {
        assertEquals(null, DockerComposeFile(content = "services: {}").editable().lock)
        assertEquals(TextLock.NOT_TEXT, DockerComposeFile(content = "# caf\uFFFD").editable().lock)
    }
}
