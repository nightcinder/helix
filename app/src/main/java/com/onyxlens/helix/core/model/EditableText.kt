package com.onyxlens.helix.core.model

import java.util.Base64

/** Why a text that was read from a host cannot be saved back without damage. */
enum class TextLock(val reason: String) {
    /** Only the start of the file was sent. */
    CUT_SHORT("This file is too long to edit here. Only the start is shown."),

    /** The file has bytes that are not text. */
    NOT_TEXT("This file is not plain text, so it can only be read here."),
}

/** A file as an editor shows it. Every editor asks this before it offers Save. */
data class EditableText(val text: String, val lock: TextLock? = null)

/** Termix puts this in place of bytes that are not UTF-8, such as Latin-1 accents. A save would keep it. */
private const val REPLACED = '\uFFFD'

fun SftpFileContent.editable(): EditableText {
    // Termix sends a file with control bytes as base64. Saved as it is, that would replace the file.
    val encoded = encoding.equals("base64", ignoreCase = true)
    val text = if (encoded) decodeBase64(content) else content
    val lock = when {
        encoded || REPLACED in text -> TextLock.NOT_TEXT
        isTruncated -> TextLock.CUT_SHORT
        else -> null
    }
    return EditableText(text, lock)
}

fun DockerComposeFile.editable(): EditableText =
    EditableText(content, if (REPLACED in content) TextLock.NOT_TEXT else null)

private fun decodeBase64(content: String): String =
    runCatching { String(Base64.getMimeDecoder().decode(content), Charsets.UTF_8) }.getOrDefault(content)
