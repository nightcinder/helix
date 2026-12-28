@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.house

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onyxlens.helix.house.HouseLink
import com.onyxlens.helix.house.HouseRoom
import com.onyxlens.helix.house.HouseUiState
import com.onyxlens.helix.house.HouseViewModel
import com.onyxlens.helix.ui.parts.PanelPages
import com.onyxlens.helix.ui.parts.RailDetail
import com.onyxlens.helix.ui.parts.RailItem
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonVariant
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import java.util.Date

/** False, as in every public build: no layout has a place for House. */
val LocalHouseEnabled = staticCompositionLocalOf { false }

/** The house behind the window. Null: House has its place, but nothing connects it to a house yet. */
val LocalHouse = staticCompositionLocalOf<HouseViewModel?> { null }

/** Under this [RailDetail] shows either its rail or the room, and the rail gives way to a list of tiles. */
private val RailMinWidth = 560.dp
private val RoomColumnMinWidth = 280.dp
private val RoomColumnGap = 32.dp
private const val MAX_ROOM_COLUMNS = 4

/** The House window. [everyRoom] shows all rooms side by side where the width allows it, instead of one at a time. */
@Composable
fun HousePanel(modifier: Modifier = Modifier, everyRoom: Boolean = false) {
    val house = LocalHouse.current
    if (house == null) {
        HouseMessage(
            title = "House is not connected yet",
            detail = "The rooms show up here once this app can talk to the house.",
            modifier = modifier,
        )
        return
    }
    val state by house.uiState.collectAsStateWithLifecycle()
    // A question of a while ago must not wait here for the next visit. What did not change must.
    DisposableEffect(house) { onDispose { house.leaveRoom() } }
    Box(modifier = modifier.fillMaxSize()) {
        when {
            state.link == HouseLink.CONNECTING ->
                HouseMessage("Connecting to the house", "The rooms show up here once it answers.")
            state.link == HouseLink.UNREACHABLE -> HouseUnreachable(state.lastUpdateMs, state.reason, house::reconnect)
            state.rooms.isEmpty() -> HouseMessage("No rooms", "The house answers, but it has no rooms to show.")
            else -> HouseRooms(state, house, everyRoom)
        }
    }
}

/** Takes the place of everything: a value from before is not what the house is now. */
@Composable
private fun HouseUnreachable(lastUpdateMs: Long?, reason: String?, onRetry: () -> Unit) {
    val context = LocalContext.current
    val lastUpdate = lastUpdateMs?.let { "Last update ${DateFormat.getTimeFormat(context).format(Date(it))}." }
    val detail = reason?.takeIf { it.isNotBlank() } ?: lastUpdate ?: "Nothing can be shown or changed until it answers."
    HouseMessage("Can't reach the house", detail) {
        HelixButton("Retry", onRetry, variant = HelixButtonVariant.Secondary)
    }
}

@Composable
private fun HouseRooms(state: HouseUiState, house: HouseViewModel, everyRoom: Boolean) {
    PanelPages(
        page = state.page,
        sameWhen = { it.id },
        pageContent = { HousePage(it, house = house, onBack = house::closePage) },
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val columns = ((maxWidth - RoomColumnGap) / (RoomColumnMinWidth + RoomColumnGap)).toInt()
            if (everyRoom && columns > 1) {
                EveryRoom(HouseView(state, house, quiet = true), columns.coerceAtMost(MAX_ROOM_COLUMNS))
            } else if (maxWidth < RailMinWidth) {
                val view = HouseView(state, house, quiet = false)
                ListThenRoom(view) { OneRoom(view, roomOpen = true) }
            } else {
                OneRoom(HouseView(state, house, quiet = false), roomOpen = state.roomOpen)
            }
        }
    }
}

@Composable
private fun OneRoom(view: HouseView, roomOpen: Boolean) {
    val state = view.state
    RailDetail(
        items = state.rooms.map { room ->
            val summary = state.roomSummary(room)
            RailItem(room.id, room.name, summary.text, summary.warning, summary.lamp?.let(::lampDot))
        },
        selected = state.room?.id,
        onSelect = view.house::selectRoom,
        detailOpen = roomOpen,
        onDetailOpenChange = view.house::setRoomOpen,
        backLabel = "All rooms",
    ) {
        val room = state.room
        if (room != null) key(room.id) {
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                RoomContent(view, room)
                Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
            }
        }
    }
}

@Composable
private fun EveryRoom(view: HouseView, columns: Int) {
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(RoomColumnGap),
        ) {
            houseColumns(view.state.rooms, columns).forEach { rooms ->
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RoomColumnGap)) {
                    rooms.forEach { room ->
                        key(room.id) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) { RoomContent(view, room) }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
    }
}

/** The whole house stands alone in the first column. Each other room goes to the column with the least in it. */
internal fun houseColumns(rooms: List<HouseRoom>, count: Int): List<List<HouseRoom>> {
    val whole = rooms.filter { it.wholeHouse }
    val fixed = if (whole.isEmpty() || count < 2) 0 else 1
    val columns = List(count) { mutableListOf<HouseRoom>() }
    if (fixed == 1) columns.first() += whole
    rooms.filter { fixed == 0 || !it.wholeHouse }.forEach { room ->
        columns.drop(fixed).minBy { column -> column.sumOf { it.tiles.size + HEADER_WEIGHT } } += room
    }
    return columns.filter { it.isNotEmpty() }
}

/** The name of a room takes about as much height as one tile. */
private const val HEADER_WEIGHT = 1

/** One message in place of the whole window. */
@Composable
internal fun HouseMessage(
    title: String,
    detail: String,
    modifier: Modifier = Modifier,
    action: @Composable () -> Unit = {},
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    ) {
        Icon(HelixIcons.House, contentDescription = null, tint = HelixTextSecondary, modifier = Modifier.size(24.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, color = HelixText, textAlign = TextAlign.Center)
        Text(
            detail,
            style = MaterialTheme.typography.bodyLarge,
            color = HelixTextSecondary,
            textAlign = TextAlign.Center,
        )
        action()
    }
}
