package com.onyxlens.helix.ui.state

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

private const val DELETE = '\u007F'
private const val ESCAPE = '\u001B'

/**
 * What the user wrote and no shell has taken yet, one text per tab. It leaves only when a connection takes it or when
 * its tab closes, and never by itself. For the main thread: a text field reads and writes it.
 */
@Stable
class TerminalDrafts {
    private val texts = mutableStateMapOf<String, String>()

    /** Whether the field to write in is open. It opens by itself when there is text to keep. */
    var fieldOpen: Boolean by mutableStateOf(false)

    fun textOf(tabId: String?): String = tabId?.let { texts[it] }.orEmpty()

    fun write(tabId: String, text: String) {
        if (text.isEmpty()) texts.remove(tabId) else texts[tabId] = text
    }

    /** Takes the text out, so that a second press has nothing to send. */
    fun take(tabId: String): String = texts.remove(tabId).orEmpty()

    /** Text can come back to a tab while another one is in front. The field shows it once its tab is there again. */
    fun cameToFront(tabId: String?) {
        if (textOf(tabId).isNotEmpty()) fieldOpen = true
    }

    /** Drops any unsent text belonging to a closed tab. */
    fun forget(tabId: String) {
        texts.remove(tabId)
    }

    /** Puts text that was not taken back in front of what was written since. */
    fun putBack(tabId: String, text: String, openField: Boolean = true) {
        write(tabId, text + textOf(tabId))
        if (openField) fieldOpen = true
    }

    fun append(tabId: String, text: String, openField: Boolean = true) {
        write(tabId, textOf(tabId) + withPlainBreaks(text))
        if (openField) fieldOpen = true
    }

    /**
     * Keeps [typed] keys as text. Backspace works on the text, and Enter starts the next line: two commands must not
     * become one. Arrows and the like have no shell to go to.
     */
    fun keepTyped(tabId: String, typed: String, openField: Boolean = true) {
        if (typed.startsWith(ESCAPE)) return
        if (typed.all { it == DELETE }) {
            write(tabId, textOf(tabId).dropLast(typed.length))
            return
        }
        val text = withPlainBreaks(typed).filter { (it >= ' ' && it != DELETE) || it == '\n' }
        val enterAlone = text.all { it == '\n' } && textOf(tabId).isEmpty()
        if (text.isNotEmpty() && !enterAlone) append(tabId, text, openField = openField)
    }

    /** The keyboard and the clipboard end a line in different ways. */
    private fun withPlainBreaks(text: String): String = text.replace("\r\n", "\n").replace('\r', '\n')

    fun keepOnly(tabIds: Set<String>) {
        texts.keys.toList().forEach { if (it !in tabIds) texts.remove(it) }
    }
}
