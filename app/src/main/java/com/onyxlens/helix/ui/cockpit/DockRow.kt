package com.onyxlens.helix.ui.cockpit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.ParentDataModifier
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp

/** Space between the items of a dock. */
internal val DockGap = 4.dp

/** Less room than this shows no readable part of a name. */
private val ShortestText = 32.dp

/** Where a row wider than its items leaves the room. */
internal enum class DockSpread {
    /** Nowhere: the row is as wide as its items. */
    NONE,

    /** Before the status chip. */
    BEFORE_CHIP,

    /** After the status chip. */
    AFTER_CHIP,
}

private data class DockItemData(
    val rank: DockRank = DockRank.TOGGLES,
    val flexible: Boolean = false,
    val fixed: Boolean = false,
) : ParentDataModifier {
    override fun Density.modifyParentData(parentData: Any?): Any = this@DockItemData
}

/** When this item of a [DockRow] gives way. */
internal fun Modifier.dockRank(rank: DockRank): Modifier = then(DockItemData(rank = rank))

/** This item of a [DockRow] takes the room that the others leave. */
internal fun Modifier.dockFlexible(): Modifier = then(DockItemData(flexible = true))

/** This item of a [DockRow] always has its full width. */
internal fun Modifier.dockFixed(): Modifier = then(DockItemData(fixed = true))

private val IntrinsicMeasurable.dockData: DockItemData
    get() = parentData as? DockItemData ?: DockItemData()

/**
 * A row that finds out from the room it gets which of its items show their labels. It asks each item for its largest
 * and its smallest width and gives it one of the two, or all the room that is left if it is flexible; [fitDockRow] and
 * [splitDock] have the rules. An item can be a DockRow itself. All of this happens while measuring, so there is no
 * frame with the wrong choice.
 */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
internal fun DockRow(
    modifier: Modifier = Modifier,
    gap: Dp = DockGap,
    spread: DockSpread = DockSpread.NONE,
    content: @Composable () -> Unit,
) {
    Layout(content, modifier, remember(gap, spread) { DockRowPolicy(gap, spread) })
}

private class DockRowPolicy(private val gap: Dp, private val spread: DockSpread) : MeasurePolicy {

    private fun widthsOf(items: List<IntrinsicMeasurable>): List<DockItemWidths> = items.map {
        val data = it.dockData
        val full = it.maxIntrinsicWidth(Constraints.Infinity)
        val smallest = if (data.fixed) full else it.minIntrinsicWidth(Constraints.Infinity)
        DockItemWidths(smallest, maxOf(smallest, full), data.rank, data.flexible)
    }

    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val gapPx = gap.roundToPx()
        val room = constraints.maxWidth
        val widths = widthsOf(measurables)
        var next = 0
        val rows = splitDock(widths, room, gapPx).map { count ->
            val range = next until next + count
            next += count
            val given = fitDockRow(widths.slice(range), room, gapPx)
            measurables.slice(range).mapIndexed { index, item ->
                item.measure(Constraints(maxWidth = given[index], maxHeight = constraints.maxHeight))
            }
        }
        val widest = rows.maxOfOrNull { row -> dockRowWidth(row.map { it.width }, gapPx) } ?: 0
        val spreads = spread != DockSpread.NONE && constraints.hasBoundedWidth
        val width = if (spreads) room else constraints.constrainWidth(widest)
        val heights = rows.map { row -> row.maxOfOrNull { it.height } ?: 0 }
        val height = constraints.constrainHeight(heights.sum() + gapPx * (rows.size - 1).coerceAtLeast(0))
        return layout(width, height) {
            // A row in a place that is higher than its items stands in the middle of it.
            var y = if (rows.size == 1) (height - heights.single()) / 2 else 0
            next = 0
            rows.forEachIndexed { index, row ->
                val data = measurables.slice(next until next + row.size).map { it.dockData }
                next += row.size
                placeRow(row, data, IntRow(width, heights[index], y, gapPx))
                y += heights[index] + gapPx
            }
        }
    }

    private class IntRow(val width: Int, val height: Int, val y: Int, val gap: Int)

    private fun Placeable.PlacementScope.placeRow(items: List<Placeable>, data: List<DockItemData>, row: IntRow) {
        val left = row.width - dockRowWidth(items.map { it.width }, row.gap)
        val chip = data.indexOfFirst { it.flexible }
        // The item that the room comes before. Without a chip, only the leading items stay at the start.
        val pushed = when {
            spread == DockSpread.NONE -> -1
            chip >= 0 -> if (spread == DockSpread.BEFORE_CHIP) chip else chip + 1
            else -> data.indexOfFirst { !it.rank.leads }
        }
        var x = if (spread == DockSpread.NONE) left / 2 else 0
        items.forEachIndexed { index, item ->
            if (index == pushed) x += left
            item.placeRelative(x, row.y + (row.height - item.height) / 2)
            if (item.width > 0) x += item.width + row.gap
        }
    }

    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int): Int =
        dockRowWidth(widthsOf(measurables).map { it.smallest }, gap.roundToPx())

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int): Int =
        dockRowWidth(widthsOf(measurables).map { it.full }, gap.roundToPx())
}

/** Shows [content] when there is room for all of it, and otherwise nothing: a label, or a whole pill. */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
internal fun DockWhole(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier, WholePolicy)
}

private object WholePolicy : MeasurePolicy {
    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val item = measurables.first()
        if (constraints.maxWidth < item.maxIntrinsicWidth(Constraints.Infinity)) return layout(0, 0) {}
        val placeable = item.measure(constraints.copy(minWidth = 0, minHeight = 0))
        return layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
    }

    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int): Int = 0

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int): Int =
        measurables.first().maxIntrinsicWidth(height)
}

/**
 * The text of the status chip. It asks for the width of [widest] and not of the text it has: the text changes all the
 * time during a stream, and the labels of the dock must not come and go with it. With [hold] it also takes that width,
 * so that nothing beside it moves. Short of room it ends in an ellipsis.
 */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
internal fun DockChipText(
    widest: String,
    style: TextStyle,
    hold: Boolean,
    modifier: Modifier = Modifier,
    text: @Composable () -> Unit,
) {
    val measurer = rememberTextMeasurer()
    val widestPx = remember(measurer, widest, style) { measurer.measure(widest, style, maxLines = 1).size.width }
    Layout(text, modifier, remember(widestPx, hold) { ChipTextPolicy(widestPx, hold) })
}

private class ChipTextPolicy(private val widestPx: Int, private val hold: Boolean) : MeasurePolicy {
    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val item = measurables.first()
        val needed = minOf(ShortestText.roundToPx(), item.maxIntrinsicWidth(Constraints.Infinity))
        if (constraints.maxWidth < needed) return layout(0, 0) {}
        val placeable = item.measure(constraints.copy(minWidth = 0, minHeight = 0))
        val held = if (hold) minOf(widestPx, constraints.maxWidth) else 0
        return layout(maxOf(placeable.width, held), placeable.height) { placeable.placeRelative(0, 0) }
    }

    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int): Int = 0

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int): Int =
        widestPx
}
