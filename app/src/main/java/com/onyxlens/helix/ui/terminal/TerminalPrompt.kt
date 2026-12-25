package com.onyxlens.helix.ui.terminal

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.text.TextLayoutResult
import com.onyxlens.helix.terminal.TerminalScreenSnapshot
import com.onyxlens.helix.ui.parts.scrollToShow
import kotlin.math.ceil

/** Where the cursor stands in the text that [buildTerminalAnnotatedString] makes of [snapshot]. */
internal fun cursorOffset(text: String, snapshot: TerminalScreenSnapshot): Int {
    val row = snapshot.cursorRow + if (snapshot.isAlternateScreen) 0 else snapshot.scrollback.size
    var start = 0
    repeat(row) { start = text.indexOf('\n', start).let { if (it < 0) text.length else it + 1 } }
    val end = text.indexOf('\n', start).let { if (it < 0) text.length else it }
    return (start + snapshot.cursorCol).coerceAtMost(end)
}

/** Top and bottom of the line that has [offset]. A long row of the shell can be more than one line here. */
internal fun TextLayoutResult.lineAt(offset: Int): IntRange {
    val line = getLineForOffset(offset.coerceIn(0, layoutInput.text.length))
    return getLineTop(line).toInt()..ceil(getLineBottom(line)).toInt()
}

/** Follows the end of the text. The line with the cursor stays in sight, also in a low window. */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
internal fun StayAtThePrompt(snapshot: TerminalScreenSnapshot?, scroll: ScrollState, cursorLine: () -> IntRange?) {
    LaunchedEffect(snapshot, scroll) {
        // A program that fills the screen starts at the top.
        val fullScreen = snapshot?.isAlternateScreen == true
        snapshotFlow { Triple(scroll.maxValue, scroll.viewportSize, cursorLine()) }.collect { (end, height, line) ->
            val from = if (fullScreen) 0 else end
            scroll.scrollTo(if (line == null || height == 0) from else scrollToShow(line, from, height))
        }
    }
}
