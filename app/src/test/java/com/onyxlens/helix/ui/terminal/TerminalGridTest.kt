package com.onyxlens.helix.ui.terminal

import com.onyxlens.helix.ui.theme.HelixFormFactor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ceil

class TerminalGridTest {
    @Test
    fun `glasses keep the 14sp floor and a phone keeps 12sp`() {
        assertEquals(14, terminalTextSp(HelixFormFactor.Xr))
        assertEquals(12, terminalTextSp(HelixFormFactor.Phone))
    }

    @Test
    fun `a full row and column fit inside the padding at every text size`() {
        listOf(12f, 14f, 36f, 42f).forEach { text ->
            val (cols, rows) = terminalGrid(widthPx = 3000, heightPx = 2000, paddingPx = 24f, textPx = text)
            assertTrue("cols at $text", cols * text * 0.6001f <= 3000 - 48)
            assertTrue("rows at $text", rows * ceil(text * 1.3f) <= 2000 - 48)
        }
    }

    @Test
    fun `rows count whole-pixel lines, so the bottom line is never cut off`() {
        // 28px text draws 37px lines, not 36.4px: 40 rows would need 1480px of the 1457px.
        assertEquals(39, terminalGrid(widthPx = 3000, heightPx = 1505, paddingPx = 24f, textPx = 28f).second)
    }

    @Test
    fun `a tiny viewport never reports less than the minimum grid`() {
        assertEquals(40 to 10, terminalGrid(widthPx = 10, heightPx = 10, paddingPx = 24f, textPx = 14f))
    }
}
