package com.onyxlens.helix.ui.parts

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import kotlin.math.roundToInt

/** A row that scrolls sideways and always shows the one child that has [child], also when either gets another size. */
@Stable
internal class KeepInSight(val scroll: ScrollState) {
    private var place by mutableStateOf<IntRange?>(null)

    val child: Modifier = Modifier.onPlaced {
        val start = it.positionInParent().x.roundToInt()
        place = start..start + it.size.width
    }

    /** Runs only when the child or the row changes, so whoever scrolls by hand is left alone. */
    suspend fun follow() = snapshotFlow { place to scroll.viewportSize }.collect { (place, width) ->
        if (place != null && width > 0) scroll.scrollTo(scrollToShow(place, scroll.value, width))
    }
}

@Composable
internal fun rememberKeepInSight(): KeepInSight {
    val scroll = rememberScrollState()
    val row = remember(scroll) { KeepInSight(scroll) }
    LaunchedEffect(row) { row.follow() }
    return row
}

/** The nearest scroll position from [now] that shows [child] in a row of [width], or its start when it is wider. */
internal fun scrollToShow(child: IntRange, now: Int, width: Int): Int = when {
    child.first < now || child.last - child.first > width -> child.first
    child.last > now + width -> child.last - width
    else -> now
}
