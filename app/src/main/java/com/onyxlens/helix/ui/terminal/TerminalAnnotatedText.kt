package com.onyxlens.helix.ui.terminal

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import com.onyxlens.helix.terminal.TerminalCell
import com.onyxlens.helix.terminal.TerminalLine
import com.onyxlens.helix.terminal.TerminalScreenSnapshot
import com.onyxlens.helix.ui.theme.HelixAction
import com.onyxlens.helix.ui.theme.HelixPanel
import com.onyxlens.helix.ui.theme.HelixText

private val DEFAULT_TERMINAL_FG = HelixText
private val DEFAULT_TERMINAL_BG = HelixPanel
private const val DIM_ALPHA = 0.6f
private const val BRIGHT_OFFSET = 8
private const val STANDARD_ANSI_MAX = 7
private const val ANSI_16_MAX = 15
private const val XTERM_CUBE_START = 16
private const val XTERM_CUBE_END = 231
private const val XTERM_GRAY_START = 232
private const val XTERM_GRAY_END = 255
private const val XTERM_CUBE_BASE = 6
private const val XTERM_CUBE_STRIDE = 36
private const val XTERM_GRAY_BASE = 8
private const val XTERM_GRAY_STEP = 10
private const val COLOR_BYTE_MASK = 0xFF
private const val COLOR_RED_SHIFT = 16
private const val COLOR_GREEN_SHIFT = 8

private val ANSI_16_PALETTE = arrayOf(
    Color(0xFF1E293B), // 0: Black
    Color(0xFFEF4444), // 1: Red
    Color(0xFF10B981), // 2: Green
    Color(0xFFF59E0B), // 3: Yellow
    Color(0xFF3B82F6), // 4: Blue
    Color(0xFFA855F7), // 5: Magenta
    Color(0xFF06B6D4), // 6: Cyan
    Color(0xFFCBD5E1), // 7: White
    Color(0xFF64748B), // 8: Bright Black (Gray)
    Color(0xFFF87171), // 9: Bright Red
    Color(0xFF34D399), // 10: Bright Green
    Color(0xFFFBBF24), // 11: Bright Yellow
    Color(0xFF60A5FA), // 12: Bright Blue
    Color(0xFFC084FC), // 13: Bright Magenta
    Color(0xFF22D3EE), // 14: Bright Cyan
    Color(0xFFF8FAFC), // 15: Bright White
)

private val XTERM_CUBE_LEVELS = intArrayOf(0, 95, 135, 175, 215, 255)

private val TEXT_DECORATION_BOTH = TextDecoration.combine(
    listOf(TextDecoration.Underline, TextDecoration.LineThrough),
)

fun resolveTerminalColor(colorCode: Int, defaultColor: Color): Color =
    when {
        colorCode == TerminalCell.DEFAULT_FG || colorCode == TerminalCell.DEFAULT_BG -> defaultColor
        TerminalCell.isTrueColor(colorCode) -> {
            val rgb = TerminalCell.extractRgb(colorCode)
            val r = (rgb ushr COLOR_RED_SHIFT) and COLOR_BYTE_MASK
            val g = (rgb ushr COLOR_GREEN_SHIFT) and COLOR_BYTE_MASK
            val b = rgb and COLOR_BYTE_MASK
            Color(r, g, b)
        }
        colorCode in 0..ANSI_16_MAX -> ANSI_16_PALETTE[colorCode]
        colorCode in XTERM_CUBE_START..XTERM_CUBE_END -> {
            val idx = colorCode - XTERM_CUBE_START
            val r = XTERM_CUBE_LEVELS[(idx / XTERM_CUBE_STRIDE) % XTERM_CUBE_BASE]
            val g = XTERM_CUBE_LEVELS[(idx / XTERM_CUBE_BASE) % XTERM_CUBE_BASE]
            val b = XTERM_CUBE_LEVELS[idx % XTERM_CUBE_BASE]
            Color(r, g, b)
        }
        colorCode in XTERM_GRAY_START..XTERM_GRAY_END -> {
            val gray = (XTERM_GRAY_BASE + (colorCode - XTERM_GRAY_START) * XTERM_GRAY_STEP)
                .coerceIn(0, COLOR_BYTE_MASK)
            Color(gray, gray, gray)
        }
        else -> defaultColor
    }

private fun resolveTextDecoration(underline: Boolean, strikethrough: Boolean): TextDecoration =
    when {
        underline && strikethrough -> TEXT_DECORATION_BOTH
        underline -> TextDecoration.Underline
        strikethrough -> TextDecoration.LineThrough
        else -> TextDecoration.None
    }

private fun TerminalCell.hasVisibleContent(): Boolean =
    char != ' ' ||
        surrogateLow != '\u0000' ||
        bgColor != TerminalCell.DEFAULT_BG ||
        inverse ||
        underline ||
        strikethrough

private fun TerminalCell.hasCustomStyle(isCursorCell: Boolean): Boolean =
    isCursorCell ||
        fgColor != TerminalCell.DEFAULT_FG ||
        bgColor != TerminalCell.DEFAULT_BG ||
        bold ||
        dim ||
        italic ||
        underline ||
        strikethrough ||
        inverse

private fun TerminalCell.sameVisualStyle(other: TerminalCell): Boolean =
    fgColor == other.fgColor &&
        bgColor == other.bgColor &&
        bold == other.bold &&
        dim == other.dim &&
        italic == other.italic &&
        underline == other.underline &&
        strikethrough == other.strikethrough &&
        inverse == other.inverse

private fun buildCellSpanStyle(cell: TerminalCell, isCursorCell: Boolean): SpanStyle {
    val fgCode = if (cell.bold && cell.fgColor in 0..STANDARD_ANSI_MAX) {
        cell.fgColor + BRIGHT_OFFSET
    } else {
        cell.fgColor
    }
    val resolvedFg = resolveTerminalColor(fgCode, DEFAULT_TERMINAL_FG)
    val resolvedBg = resolveTerminalColor(cell.bgColor, Color.Unspecified)
    val effectiveFg: Color
    val effectiveBg: Color
    when {
        isCursorCell -> {
            effectiveFg = DEFAULT_TERMINAL_BG
            effectiveBg = HelixAction
        }
        cell.inverse -> {
            effectiveFg = if (resolvedBg == Color.Unspecified) DEFAULT_TERMINAL_BG else resolvedBg
            effectiveBg = resolvedFg
        }
        else -> {
            effectiveFg = resolvedFg
            effectiveBg = resolvedBg
        }
    }
    val finalFg = if (cell.dim && !isCursorCell) effectiveFg.copy(alpha = DIM_ALPHA) else effectiveFg
    return SpanStyle(
        color = finalFg,
        background = effectiveBg,
        fontWeight = if (cell.bold || isCursorCell) FontWeight.Bold else FontWeight.Normal,
        fontStyle = if (cell.italic) FontStyle.Italic else FontStyle.Normal,
        textDecoration = resolveTextDecoration(cell.underline, cell.strikethrough),
    )
}

private fun findLastContentCol(cells: List<TerminalCell>): Int {
    for (c in cells.lastIndex downTo 0) {
        if (cells[c].hasVisibleContent()) return c
    }
    return -1
}

private fun findLastNonEmptyRow(
    snapshot: TerminalScreenSnapshot,
    isAlternateScreen: Boolean,
    totalRows: Int,
): Int {
    val scrollbackSize = if (isAlternateScreen) 0 else snapshot.scrollback.size
    for (r in (totalRows - 1) downTo 0) {
        val row = if (r < scrollbackSize) snapshot.scrollback[r] else snapshot.lines[r - scrollbackSize]
        if (findLastContentCol(row.cells) >= 0) return r
    }
    return -1
}

private class StyleRunTracker(private val builder: AnnotatedString.Builder) {
    private var runStart = -1
    private var runTemplate = TerminalCell.EMPTY
    private var runIsCursor = false

    fun onCell(cell: TerminalCell, cellStart: Int, isCursorCell: Boolean) {
        if (!cell.hasCustomStyle(isCursorCell)) {
            flush(cellStart)
            return
        }
        val matchesRun = runStart >= 0 &&
            isCursorCell == runIsCursor &&
            !isCursorCell &&
            cell.sameVisualStyle(runTemplate)
        if (!matchesRun) {
            flush(cellStart)
            runStart = cellStart
            runTemplate = cell
            runIsCursor = isCursorCell
        }
    }

    fun flush(endIndex: Int) {
        if (runStart < 0) return
        builder.addStyle(buildCellSpanStyle(runTemplate, runIsCursor), runStart, endIndex)
        runStart = -1
    }
}

private fun AnnotatedString.Builder.appendTerminalLine(
    line: TerminalLine,
    isCursorRow: Boolean,
    cursorCol: Int,
) {
    val cells = line.cells
    var lastCol = findLastContentCol(cells)
    if (isCursorRow) {
        lastCol = maxOf(lastCol, cursorCol.coerceAtMost((cells.size - 1).coerceAtLeast(0)))
    }
    if (lastCol < 0) return

    val tracker = StyleRunTracker(this)
    for (c in 0..lastCol) {
        val cell = if (c < cells.size) cells[c] else TerminalCell.EMPTY
        val cellStart = length
        append(cell.char)
        if (cell.surrogateLow != '\u0000') {
            append(cell.surrogateLow)
        }
        tracker.onCell(cell, cellStart, isCursorRow && c == cursorCol)
    }
    tracker.flush(length)
}

/**
 * Builds an [AnnotatedString] from a [TerminalScreenSnapshot] supporting:
 * - 16-color standard/bright ANSI palette
 * - 256-color xterm color cube & grayscale ramp
 * - 24-bit TrueColor (`38;2;r;g;b` / `48;2;r;g;b`)
 * - Bold, dim, italic, underline, strikethrough, and inverse attributes
 * - Active cursor cell highlight
 */
fun buildTerminalAnnotatedString(
    snapshot: TerminalScreenSnapshot,
    isAlternateScreen: Boolean,
    showCursor: Boolean = true,
): AnnotatedString = buildAnnotatedString {
    val scrollbackSize = if (isAlternateScreen) 0 else snapshot.scrollback.size
    val totalRows = scrollbackSize + snapshot.lines.size
    if (totalRows <= 0) return@buildAnnotatedString

    val cursorTargetRow = if (isAlternateScreen) {
        snapshot.cursorRow
    } else {
        scrollbackSize + snapshot.cursorRow
    }
    val maxRow = if (isAlternateScreen) {
        totalRows - 1
    } else {
        val lastNonEmpty = findLastNonEmptyRow(snapshot, isAlternateScreen = false, totalRows = totalRows)
        maxOf(lastNonEmpty, if (showCursor) cursorTargetRow else -1)
    }
    if (maxRow < 0) return@buildAnnotatedString

    val upperRow = maxRow.coerceAtMost(totalRows - 1)
    for (r in 0..upperRow) {
        val line = if (r < scrollbackSize) snapshot.scrollback[r] else snapshot.lines[r - scrollbackSize]
        appendTerminalLine(
            line = line,
            isCursorRow = showCursor && r == cursorTargetRow,
            cursorCol = snapshot.cursorCol,
        )
        if (r < upperRow) {
            append('\n')
        }
    }
}
