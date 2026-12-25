package com.onyxlens.helix.ui.terminal

import com.onyxlens.helix.terminal.TerminalCell
import com.onyxlens.helix.terminal.TerminalLine
import com.onyxlens.helix.terminal.TerminalScreenSnapshot
import org.junit.Assert.assertEquals
import org.junit.Test

class TerminalPromptTest {
    private fun line(text: String) = TerminalLine(text.map { TerminalCell(char = it) })

    private fun screen(row: Int, col: Int, full: Boolean) = TerminalScreenSnapshot(
        cols = 10,
        rows = 3,
        cursorRow = row,
        cursorCol = col,
        lines = listOf("one", "two", "three").map(::line),
        scrollback = listOf(line("before")),
        visibleText = "",
        isAlternateScreen = full,
    )

    private fun marked(snapshot: TerminalScreenSnapshot): List<String> {
        val before = if (snapshot.isAlternateScreen) emptyList() else snapshot.scrollback
        val text = (before + snapshot.lines).joinToString("\n") { it.text }
        return StringBuilder(text).insert(cursorOffset(text, snapshot), '|').lines()
    }

    @Test
    fun theCursorIsFound_withAndWithoutTheTextBefore() {
        assertEquals(listOf("before", "one", "t|wo", "three"), marked(screen(row = 1, col = 1, full = false)))
        assertEquals(listOf("one", "t|wo", "three"), marked(screen(row = 1, col = 1, full = true)))
    }

    @Test
    fun behindTheText_itIsAtTheEndOfItsLine() {
        assertEquals(listOf("one|", "two", "three"), marked(screen(row = 0, col = 9, full = true)))
        assertEquals(listOf("one", "two", "three|"), marked(screen(row = 7, col = 0, full = true)))
    }
}
