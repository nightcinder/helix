@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.house

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.onyxlens.helix.house.HouseRoom
import com.onyxlens.helix.house.HouseTile
import com.onyxlens.helix.house.RoomControl
import com.onyxlens.helix.house.allLights
import com.onyxlens.helix.house.lamps
import com.onyxlens.helix.ui.cockpit.DockTouchTarget
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonSize
import com.onyxlens.helix.ui.theme.HelixButtonVariant
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import com.onyxlens.helix.ui.theme.HelixWarning

/** A room from top to bottom: who is in charge, what can be set, then what can only be read. */
@Composable
internal fun RoomContent(view: HouseView, room: HouseRoom) {
    val tiles = room.tiles
    RoomHeader(view, room)
    if (room.wholeHouse) WholeHouseLights(view)
    view.state.allLights(room)?.let { AllLightsTile(view, room, it) }
    tiles.filterIsInstance<HouseTile.Level>().forEach { LevelTile(view, it) }
    tiles.filterIsInstance<HouseTile.Door>().forEach { DoorTile(view, it) }
    tiles.filterIsInstance<HouseTile.Stepper>().forEach { StepperTile(view, it) }
    tiles.filterIsInstance<HouseTile.Scene>().forEach { SceneRow(view, it) }
    PageTiles(tiles.filterIsInstance<HouseTile.Page>(), view.house::openPage)
    val lines = tiles.filterIsInstance<HouseTile.Status>()
    if (lines.isNotEmpty()) Column { lines.forEach { StatusLine(it) } }
}

@Composable
private fun RoomHeader(view: HouseView, room: HouseRoom) {
    val control = room.control
    TileParts(
        modifier = Modifier.fillMaxWidth().heightIn(min = DockTouchTarget),
        text = {
            Column {
                Text(
                    room.name,
                    style = MaterialTheme.typography.headlineSmall,
                    color = HelixText,
                    modifier = Modifier.semantics { heading() },
                )
                view.state.roomLine(room)?.let { SmallText(it) }
            }
        },
    ) {
        when (control) {
            is RoomControl.Held -> HelixButton(
                label = "Resume now",
                onClick = { view.house.commands.set(room.id, RoomControl.Automatic.value) },
                variant = HelixButtonVariant.Secondary,
                pending = view.state.goingTo(room.id) != null,
            )
            RoomControl.Automatic -> SmallText("Automatic")
            null -> Unit
        }
    }
    if (view.state.hasFailed(room.id)) DidNotChange(view, room.id, room.name)
}

@Composable
private fun WholeHouseLights(view: HouseView) {
    val text = view.state.wholeHouseLights() ?: return
    val anyOn = view.state.rooms.any { room -> room.lamps.any { it.answers && view.state.shownPercent(it) > 0 } }
    TileRow(text = { TileName(text) }) {
        if (anyOn) {
            HelixButton(
                label = "Turn all off",
                onClick = view.house.lights::turnAllOff,
                variant = HelixButtonVariant.Secondary,
                size = HelixButtonSize.Medium,
            )
        }
    }
}

/** What became of a command that the house did not follow, and the way to ask again. */
@Composable
internal fun DidNotChange(view: HouseView, id: String, name: String) {
    TileParts(text = { DidNotChangeText() }, modifier = Modifier.fillMaxWidth()) { RetryButton(view, id, name) }
}

@Composable
internal fun DidNotChangeText() = Text(
    "Didn't change",
    style = MaterialTheme.typography.bodyMedium,
    color = HelixWarning,
    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
)

@Composable
internal fun RetryButton(view: HouseView, id: String, name: String) = HelixButton(
    label = "Retry",
    onClick = { view.house.commands.retry(id) },
    variant = HelixButtonVariant.Secondary,
    size = HelixButtonSize.Medium,
    modifier = Modifier.semantics { contentDescription = "Retry, $name" },
)

@Composable
internal fun SmallText(text: String, warning: Boolean = false) = Text(
    text,
    style = MaterialTheme.typography.bodyMedium,
    color = if (warning) HelixWarning else HelixTextSecondary,
)
