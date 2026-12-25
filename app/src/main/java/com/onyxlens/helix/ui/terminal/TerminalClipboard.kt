package com.onyxlens.helix.ui.terminal

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context

private fun clipboard(context: Context): ClipboardManager? =
    context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager

internal fun hasClipboardContent(context: Context): Boolean = clipboard(context)?.hasPrimaryClip() == true

internal fun readClipboardText(context: Context): String? =
    clipboard(context)
        ?.primaryClip
        ?.takeIf { it.itemCount > 0 }
        ?.getItemAt(0)
        ?.coerceToText(context)
        ?.toString()

/** False when there was nothing to copy. */
internal fun copyToClipboard(context: Context, text: String): Boolean {
    val target = clipboard(context)
    if (target == null || text.isBlank()) return false
    target.setPrimaryClip(ClipData.newPlainText("Helix", text))
    return true
}
