package com.onyxlens.helix.ui.cockpit

import androidx.compose.ui.unit.Constraints

/** What gives way when a dock is short of room, first to last. After these only the text of the status chip is left. */
internal enum class DockRank(
    /** Stands at the start, and gets a row of its own when one row is not enough. */
    val leads: Boolean = false,
) {
    /** The labels of the dock's own buttons. */
    TOGGLES,

    /** The labels of the stream controls. */
    STREAM,

    /** The labels of the area tabs. */
    TABS(leads = true),

    /** The name of the display. */
    DISPLAY(leads = true),
}

/** The widths a dock item can have: [full], with its label, or [smallest]. A [flexible] one takes any between them. */
internal data class DockItemWidths(
    val smallest: Int,
    val full: Int,
    val rank: DockRank = DockRank.TOGGLES,
    val flexible: Boolean = false,
)

/** The width of a row. An item without a width has no gap either. */
internal fun dockRowWidth(widths: List<Int>, gap: Int): Int =
    widths.sum() + gap * (widths.count { it > 0 } - 1).coerceAtLeast(0)

/**
 * The width for each item of one row. One [DockRank] after the other gives way until the rest fits in [room], so items
 * of one rank always look the same. A flexible item gets what is left. The answer depends on nothing but the arguments.
 */
internal fun fitDockRow(items: List<DockItemWidths>, room: Int, gap: Int): List<Int> {
    fun widthsWhen(ranksGone: Int) = items.map {
        if (!it.flexible && it.rank.ordinal < ranksGone) it.smallest else it.full
    }

    val ranks = DockRank.entries.size
    val widths = (0..ranks).map(::widthsWhen).firstOrNull { dockRowWidth(it, gap) <= room } ?: widthsWhen(ranks)
    val left = if (room == Constraints.Infinity) null else room - dockRowWidth(widths, gap)
    return items.mapIndexed { index, item ->
        when {
            !item.flexible -> widths[index]
            left == null -> Constraints.Infinity
            else -> (widths[index] + left).coerceAtLeast(item.smallest)
        }
    }
}

/**
 * How many items each row gets. It is one row as long as the smallest widths fit in [room]. After that the leading
 * items get their own row and the others fill as many rows as they need, so none is ever out of view.
 */
internal fun splitDock(items: List<DockItemWidths>, room: Int, gap: Int): List<Int> {
    if (dockRowWidth(items.map { it.smallest }, gap) <= room) return listOf(items.size)
    val rows = mutableListOf<MutableList<DockItemWidths>>()
    items.forEach { item ->
        val row = rows.lastOrNull()
        val fits = row != null && row.last().rank.leads == item.rank.leads &&
            dockRowWidth(row.map { it.smallest } + item.smallest, gap) <= room
        if (row != null && fits) row += item else rows += mutableListOf(item)
    }
    return rows.map { it.size }
}
