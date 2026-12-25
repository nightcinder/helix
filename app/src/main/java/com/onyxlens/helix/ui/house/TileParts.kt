@file:OptIn(ExperimentalLayoutApi::class)

package com.onyxlens.helix.ui.house

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp

private val PartGap = 8.dp

/** With this much width a text that takes more than one line still reads well. */
private val ReadableWidth = 160.dp

/**
 * [text], with [actions] at the end of the same row. Where that leaves the text too little width, as in a column of the
 * glasses, the actions go under it, and under each other if they have to. Give [text] and [actions] no weight.
 */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
internal fun TileParts(text: @Composable () -> Unit, modifier: Modifier = Modifier, actions: @Composable () -> Unit) {
    Layout(
        modifier = modifier,
        content = {
            Box { text() }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(PartGap, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(PartGap / 2),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) { actions() }
        },
    ) { (textPart, actionsPart), constraints ->
        val width = constraints.maxWidth
        val loose = Constraints(maxWidth = width)
        val placedActions = actionsPart.measure(loose)
        val beside = if (placedActions.width == 0) width else width - placedActions.width - PartGap.roundToPx()
        val oneRow = beside >= minOf(textPart.maxIntrinsicWidth(Constraints.Infinity), ReadableWidth.roundToPx())
        val placedText = textPart.measure(if (oneRow) loose.copy(maxWidth = beside) else loose)
        val needed =
            if (oneRow) maxOf(placedText.height, placedActions.height) else placedText.height + placedActions.height
        val height = maxOf(needed, constraints.minHeight)
        layout(width, height) {
            val top = (height - needed) / 2
            val end = width - placedActions.width
            if (oneRow) {
                placedText.placeRelative(0, top + (needed - placedText.height) / 2)
                placedActions.placeRelative(end, top + (needed - placedActions.height) / 2)
            } else {
                placedText.placeRelative(0, top)
                placedActions.placeRelative(end, top + placedText.height)
            }
        }
    }
}
