@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.house

import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.house.HouseTile
import com.onyxlens.helix.house.HouseValue
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonSize
import com.onyxlens.helix.ui.theme.HelixButtonVariant
import kotlinx.coroutines.delay

/** The button that opens stands where the one that asked was, so the rest of a double press lands on it. */
internal const val ASK_SETTLE_MS = 600L

/** Opening asks once, right here. The question goes when the door opens, the room is left or the house is gone. */
@Composable
internal fun DoorTile(view: HouseView, tile: HouseTile.Door) {
    if (view.state.askingId == tile.id) {
        DoorQuestion(view, tile)
        return
    }
    val commands = view.house.commands
    val target = view.state.pending[tile.id]?.target as? HouseValue.Shut
    val goingTo = target?.shut ?: tile.shut
    val failed = tile.id in view.state.unchanged
    TileRow(
        text = {
            TileName(tile.name) {
                val state = if (target == null) doorState(tile.kind, tile.shut) else doorMoving(tile.kind, target.shut)
                val note = tile.note.takeIf { target == null }
                SmallText(listOfNotNull(state, note).joinToString(", "), warning = tile.warning && target == null)
                if (failed) DidNotChangeText()
            }
        },
    ) {
        if (failed) RetryButton(view, tile.id, tile.name)
        val action = doorAction(tile.kind, shut = !goingTo)
        TileButton(action, { commands.pressDoor(tile.id) }, description = "$action ${tile.name}")
    }
}

@Composable
private fun DoorQuestion(view: HouseView, tile: HouseTile.Door) {
    val commands = view.house.commands
    val action = doorAction(tile.kind, shut = false)
    var ready by remember(tile.id) { mutableStateOf(false) }
    LaunchedEffect(tile.id) {
        // Counts from the moment the question is on screen.
        withFrameNanos { }
        delay(ASK_SETTLE_MS)
        ready = true
    }
    TileRow(text = { TileName("$action ${tile.name}?") }) {
        TileButton("Cancel", commands::dismissQuestion)
        TileButton(
            action,
            onClick = { if (ready) commands.openAskedDoor() },
            variant = HelixButtonVariant.Primary,
            enabled = ready,
        )
    }
}

@Composable
private fun TileButton(
    label: String,
    onClick: () -> Unit,
    description: String = label,
    variant: HelixButtonVariant = HelixButtonVariant.Secondary,
    enabled: Boolean = true,
) = HelixButton(
    label = label,
    onClick = onClick,
    variant = variant,
    size = HelixButtonSize.Medium,
    enabled = enabled,
    modifier = Modifier.widthIn(min = 88.dp).semantics { contentDescription = description },
)
