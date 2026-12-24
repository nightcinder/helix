@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.house

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.house.HouseTile
import com.onyxlens.helix.house.HouseValue
import com.onyxlens.helix.house.SceneOption
import com.onyxlens.helix.ui.cockpit.DockTouchTarget
import com.onyxlens.helix.ui.theme.CornerLarge
import com.onyxlens.helix.ui.theme.CornerMedium
import com.onyxlens.helix.ui.theme.HelixControl
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import com.onyxlens.helix.ui.theme.HelixTile
import com.onyxlens.helix.ui.theme.HelixWarning
import com.onyxlens.helix.ui.theme.helixItem
import com.onyxlens.helix.ui.theme.helixItemColors

private const val SCENES_IN_A_ROW = 4
private const val PAGES_IN_A_ROW = 2

/** Under this width two pages or four scenes side by side leave no room for their names. */
private val NarrowTiles = 260.dp

/** The tile under everything but the bars. */
@Composable
internal fun TileRow(
    text: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable () -> Unit = {},
) = TileParts(
    text = text,
    modifier = modifier
        .fillMaxWidth()
        .helixItem(helixItemColors(selected = false, idleContainer = HelixTile), RoundedCornerShape(CornerLarge))
        .heightIn(min = HouseTileHeight)
        .padding(start = 16.dp, top = 4.dp, end = 4.dp, bottom = 4.dp),
    actions = actions,
)

@Composable
internal fun TileName(name: String, modifier: Modifier = Modifier, note: @Composable () -> Unit = {}) {
    Column(modifier = modifier.padding(vertical = 4.dp)) {
        Text(name, style = MaterialTheme.typography.bodyLarge, color = HelixText)
        note()
    }
}

@Composable
internal fun StepperTile(view: HouseView, tile: HouseTile.Stepper) {
    val failed = tile.id in view.state.unchanged
    TileRow(
        text = {
            TileName(tile.name) {
                tile.note?.let { SmallText(it) }
                if (failed) DidNotChangeText()
            }
        },
    ) {
        if (failed) RetryButton(view, tile.id, tile.name)
        StepButtons(view, tile)
    }
}

/** Stays in one piece, also where the row does not. */
@Composable
private fun StepButtons(view: HouseView, tile: HouseTile.Stepper) {
    val number = (view.state.shown(tile.id) as? HouseValue.Number)?.number ?: tile.number
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        StepButton(HelixIcons.Minus, "${tile.name} down", enabled = number > tile.range.first) {
            view.house.commands.step(tile.id, up = false)
        }
        Text(
            "$number${tile.unit}",
            style = MaterialTheme.typography.bodyLarge,
            color = HelixText,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(min = 36.dp),
        )
        StepButton(HelixIcons.Add, "${tile.name} up", enabled = number < tile.range.last) {
            view.house.commands.step(tile.id, up = true)
        }
    }
}

@Composable
private fun StepButton(icon: ImageVector, description: String, enabled: Boolean, onClick: () -> Unit) {
    val colors = helixItemColors(selected = false, idleContainer = HelixControl)
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(DockTouchTarget).helixItem(colors, RoundedCornerShape(CornerMedium)),
    ) {
        Icon(icon, contentDescription = description, modifier = Modifier.size(20.dp))
    }
}

@Composable
internal fun SceneRow(view: HouseView, tile: HouseTile.Scene) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SmallText(tile.name)
        BoxWithConstraints {
            SceneButtons(view, tile, perRow = if (maxWidth < NarrowTiles) SCENES_IN_A_ROW / 2 else SCENES_IN_A_ROW)
        }
        if (tile.id in view.state.unchanged) DidNotChange(view, tile.id, tile.name)
    }
}

@Composable
private fun SceneButtons(view: HouseView, tile: HouseTile.Scene, perRow: Int) {
    val active = (view.state.shown(tile.id) as? HouseValue.Choice)?.optionId
    Column(modifier = Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        tile.options.chunked(perRow).forEach { options ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                options.forEach { option ->
                    SceneButton(option, option.id == active, Modifier.weight(1f)) {
                        view.house.commands.set(tile.id, HouseValue.Choice(option.id))
                    }
                }
                repeat(perRow - options.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun SceneButton(option: SceneOption, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = helixItemColors(selected = active, idleContainer = HelixTile)
    Box(
        modifier = modifier
            .helixItem(colors, RoundedCornerShape(CornerLarge))
            .selectable(selected = active, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = DockTouchTarget)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            option.name,
            style = MaterialTheme.typography.labelLarge,
            color = colors.content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Two side by side where there is room; the last one of an odd number takes the whole row. */
@Composable
internal fun PageTiles(pages: List<HouseTile.Page>, onOpen: (String) -> Unit) {
    if (pages.isEmpty()) return
    BoxWithConstraints {
        val perRow = if (maxWidth < NarrowTiles) 1 else PAGES_IN_A_ROW
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            pages.chunked(perRow).forEach { row ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { PageTile(it, Modifier.weight(1f)) { onOpen(it.id) } }
                }
            }
        }
    }
}

@Composable
private fun PageTile(page: HouseTile.Page, modifier: Modifier, onOpen: () -> Unit) {
    Row(
        modifier = modifier
            .helixItem(helixItemColors(selected = false, idleContainer = HelixTile), RoundedCornerShape(CornerLarge))
            .clickable(role = Role.Button, onClick = onOpen)
            .heightIn(min = HouseTileHeight)
            .padding(start = 16.dp, top = 4.dp, end = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TileName(page.name, Modifier.weight(1f)) { page.note?.let { SmallText(it) } }
        Icon(
            HelixIcons.ChevronRight,
            contentDescription = null,
            tint = HelixTextSecondary,
            modifier = Modifier.size(20.dp),
        )
    }
}

/** Plain text, because there is nothing to press. */
@Composable
internal fun StatusLine(line: HouseTile.Status) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (line.warning) {
            Icon(
                HelixIcons.Warning,
                contentDescription = "Warning",
                tint = HelixWarning,
                modifier = Modifier.size(18.dp),
            )
        }
        SmallText(line.name, line.warning)
    }
}
