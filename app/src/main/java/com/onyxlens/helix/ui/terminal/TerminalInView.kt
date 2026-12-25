package com.onyxlens.helix.ui.terminal

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.text.selection.SelectionState
import androidx.compose.runtime.Stable
import androidx.compose.ui.text.TextLayoutResult

/** What the user sees of one session: the text as it is drawn, how far it is scrolled, and what is selected in it. */
@Stable
internal class TerminalInView(val selection: SelectionState, val scroll: ScrollState) {
    /** Null while the session has no text. */
    var drawn: TextLayoutResult? = null

    private var selectedAtPress = ""

    /** A press on Copy takes the focus, and the selection goes with it. So it is read when the press begins. */
    fun copyPressed() {
        selectedAtPress = selected()
    }

    /** The selection. Without one the lines on screen, which are older ones after scrolling up. */
    fun textToCopy(): String {
        val text = selected().ifEmpty { selectedAtPress }.ifEmpty { drawn?.let(::linesOnScreen).orEmpty() }
        selectedAtPress = ""
        return text
    }

    private fun selected(): String = selection.selectedTexts.joinToString("\n") { it.text }

    private fun linesOnScreen(text: TextLayoutResult): String {
        val top = scroll.value.toFloat()
        val bottom = top + scroll.viewportSize
        // A line that is cut off counts when its middle shows.
        val lines = (0 until text.lineCount).filter {
            (text.getLineTop(it) + text.getLineBottom(it)) / 2 in top..bottom
        }
        if (lines.isEmpty()) return ""
        return text.layoutInput.text.text
            .substring(text.getLineStart(lines.first()), text.getLineEnd(lines.last()))
            .lines()
            .joinToString("\n") { it.trimEnd() }
            .trimEnd()
    }
}
