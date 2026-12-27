@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.house

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.ui.theme.CornerLarge
import com.onyxlens.helix.ui.theme.HelixMotion
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import com.onyxlens.helix.ui.theme.HelixTile
import com.onyxlens.helix.ui.theme.HelixWarning
import com.onyxlens.helix.ui.theme.helixItem
import com.onyxlens.helix.ui.theme.helixItemColors
import com.onyxlens.helix.ui.theme.rememberReducedMotion

private const val SLIDE_FRACTION = 12
private val DotSize = 8.dp

/** Where one room fills the width: the list of rooms, then [room] with its own way back. */
@Composable
internal fun ListThenRoom(view: HouseView, room: @Composable () -> Unit) {
    val reduced = rememberReducedMotion()
    AnimatedContent(
        targetState = view.state.roomOpen,
        transitionSpec = {
            val easing = HelixMotion.StandardEasing
            val enter = fadeIn(tween(HelixMotion.STANDARD_MS, easing = easing))
            val towards = if (targetState) 1 else -1
            val slide = slideInHorizontally(tween(HelixMotion.STANDARD_MS, easing = easing)) {
                towards * it / SLIDE_FRACTION
            }
            (if (reduced) enter else enter + slide) togetherWith fadeOut(tween(HelixMotion.FAST_MS))
        },
        label = "houseRoom",
        modifier = Modifier.fillMaxSize(),
    ) { open -> if (open) room() else RoomList(view) }
}

/** Nothing is open here, so no room is marked. */
@Composable
private fun RoomList(view: HouseView) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            "House",
            style = MaterialTheme.typography.headlineSmall,
            color = HelixText,
            modifier = Modifier.padding(bottom = 8.dp).semantics { heading() },
        )
        view.state.rooms.forEach { room ->
            key(room.id) {
                RoomRow(room.name, view.state.roomSummary(room)) {
                    view.house.selectRoom(room.id)
                    view.house.setRoomOpen(true)
                }
            }
        }
        Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
    }
}

@Composable
private fun RoomRow(name: String, summary: RoomSummary, onOpen: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .helixItem(helixItemColors(selected = false, idleContainer = HelixTile), RoundedCornerShape(CornerLarge))
            .clickable(role = Role.Button, onClick = onOpen)
            .heightIn(min = 64.dp)
            .padding(start = 16.dp, top = 8.dp, end = 14.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = HelixText,
            )
            Text(
                summary.text,
                style = MaterialTheme.typography.bodyMedium,
                color = if (summary.warning) HelixWarning else HelixTextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        summary.lamp?.let { Box(Modifier.size(DotSize).background(lampDot(it), CircleShape)) }
    }
}
