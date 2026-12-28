@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.parts

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.ui.theme.CornerLarge
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixMotion
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import com.onyxlens.helix.ui.theme.HelixWarning
import com.onyxlens.helix.ui.theme.helixItemColors
import com.onyxlens.helix.ui.theme.pressScale
import com.onyxlens.helix.ui.theme.rememberReducedMotion

private val RailWidth = 196.dp
private val RailItemHeight = 56.dp

/** Under this the rail and a detail beside it are both too narrow to read, so they take turns. */
internal val TwoPaneMinWidth = 560.dp

@Immutable
data class RailItem<K : Any>(
    val key: K,
    val name: String,
    val summary: String,
    val warning: Boolean = false,
    /** A dot at the end of the row. It repeats what [summary] says in words. */
    val dot: Color? = null,
)

/**
 * A list of things and the one that is picked. Side by side when there is room; otherwise the list first, then the
 * detail with a way back. [detailOpen] only matters in that second case.
 */
@Composable
fun <K : Any> RailDetail(
    items: List<RailItem<K>>,
    selected: K?,
    onSelect: (K) -> Unit,
    detailOpen: Boolean,
    onDetailOpenChange: (Boolean) -> Unit,
    backLabel: String,
    modifier: Modifier = Modifier,
    detail: @Composable () -> Unit,
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        if (maxWidth >= TwoPaneMinWidth) {
            Row(
                modifier = Modifier.fillMaxSize().padding(start = 24.dp, top = 24.dp, end = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Rail(items, selected, onSelect, Modifier.width(RailWidth).fillMaxHeight())
                Box(modifier = Modifier.weight(1f).fillMaxHeight()) { detail() }
            }
        } else {
            val reduced = rememberReducedMotion()
            BackHandler(enabled = detailOpen) { onDetailOpenChange(false) }
            AnimatedContent(
                targetState = detailOpen,
                transitionSpec = {
                    val easing = HelixMotion.StandardEasing
                    val enter = fadeIn(tween(HelixMotion.STANDARD_MS, easing = easing))
                    val towards = if (targetState) 1 else -1
                    val slide = slideInHorizontally(tween(HelixMotion.STANDARD_MS, easing = easing)) {
                        towards * it / SLIDE_FRACTION
                    }
                    (if (reduced) enter else enter + slide) togetherWith fadeOut(tween(HelixMotion.FAST_MS))
                },
                label = "railDetail",
                modifier = Modifier.fillMaxSize(),
            ) { open ->
                if (open) {
                    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                        BackRow(backLabel) { onDetailOpenChange(false) }
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) { detail() }
                    }
                } else {
                    Rail(
                        items = items,
                        selected = selected,
                        onSelect = {
                            onSelect(it)
                            onDetailOpenChange(true)
                        },
                        modifier = Modifier.fillMaxSize().padding(start = 16.dp, top = 16.dp, end = 16.dp),
                    )
                }
            }
        }
    }
}

private const val SLIDE_FRACTION = 12

@Composable
private fun <K : Any> Rail(items: List<RailItem<K>>, selected: K?, onSelect: (K) -> Unit, modifier: Modifier) {
    val slide = remember { SelectionSlide() }
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .slidingSelection(slide, selected, CornerLarge)
            .selectableGroup()
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items.forEach { item ->
            RailRow(item, item.key == selected, Modifier.slideItem(slide, item.key)) { onSelect(item.key) }
        }
    }
}

@Composable
private fun <K : Any> RailRow(item: RailItem<K>, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = helixItemColors(selected)
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .pressScale(interaction)
            .heightIn(min = RailItemHeight)
            .clip(RoundedCornerShape(CornerLarge))
            .selectable(
                selected = selected,
                interactionSource = interaction,
                indication = LocalIndication.current,
                role = Role.Tab,
                onClick = onClick,
            )
            .then(item.dot?.let { Modifier.railDot(it) } ?: Modifier)
            .padding(start = 16.dp, top = 8.dp, end = if (item.dot != null) 28.dp else 16.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            item.name,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = colors.content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            item.summary,
            style = MaterialTheme.typography.bodyMedium,
            color = if (item.warning) HelixWarning else colors.secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 8 dp, 14 dp from the end, inside a wider end padding: it takes no room from the text and does not cover it. */
private fun Modifier.railDot(color: Color): Modifier = drawBehind {
    drawCircle(color, radius = 4.dp.toPx(), center = Offset(size.width - 18.dp.toPx(), size.height / 2))
}

@Composable
private fun BackRow(label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .heightIn(min = RailItemHeight)
            .clip(RoundedCornerShape(CornerLarge))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(HelixIcons.Back, contentDescription = null, tint = HelixTextSecondary, modifier = Modifier.size(20.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = HelixTextSecondary)
    }
}
