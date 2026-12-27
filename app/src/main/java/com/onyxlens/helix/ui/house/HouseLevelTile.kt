@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.house

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.house.AllLights
import com.onyxlens.helix.house.HouseRoom
import com.onyxlens.helix.house.HouseTile
import com.onyxlens.helix.house.LevelKind
import com.onyxlens.helix.house.levelStep
import com.onyxlens.helix.ui.cockpit.DockTouchTarget
import com.onyxlens.helix.ui.theme.CornerLarge
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTile
import com.onyxlens.helix.ui.theme.helixItem
import com.onyxlens.helix.ui.theme.helixItemColors
import com.onyxlens.helix.ui.theme.rememberReducedMotion
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal val HouseTileHeight = 56.dp

/** The icon stands before the bar, so the bar starts here and a level of 0 has no width. */
private val BarStart = 56.dp
private val BarLine = 2.dp
private val BarLineInset = 8.dp
private const val BAR_MS = 280
private const val TICK_ALPHA = 0.7f
private const val NO_ANSWER_ALPHA = 0.6f
private const val PERCENT = 100f

private val WarmGlow = Color(color = 0xFFF6DDB4)
private val NeutralGlow = Color(color = 0xFFFFF6E8)
private val PlainFill = Color(color = 0xFF4D594D)
private val WarmDot = Color(color = 0xFFE3AE66)
private val NeutralDot = Color(color = 0xFFEADFC4)

private const val WARM_CHROMA = 0.078f
private const val WARM_HUE = 72.0
private const val NEUTRAL_CHROMA = 0.03f
private const val NEUTRAL_HUE = 105.0
private const val FILL_LIGHTNESS = 0.45f
private const val FILL_LIGHTNESS_PER_PERCENT = 0.0009f
private const val HALF_TURN_DEGREES = 180.0

internal fun lampDot(kind: LevelKind): Color = if (kind == LevelKind.WARM_LAMP) WarmDot else NeutralDot

/** Brass for a warm lamp and cream for a neutral one, a little lighter the higher it is set. */
private fun fillOf(kind: LevelKind, percent: Int): Color {
    val lightness = FILL_LIGHTNESS + FILL_LIGHTNESS_PER_PERCENT * percent
    return when (kind) {
        LevelKind.WARM_LAMP -> oklch(lightness, WARM_CHROMA, WARM_HUE)
        LevelKind.NEUTRAL_LAMP -> oklch(lightness, NEUTRAL_CHROMA, NEUTRAL_HUE)
        LevelKind.CURTAIN -> PlainFill
    }
}

private fun oklch(lightness: Float, chroma: Float, hueDegrees: Double): Color {
    val hue = hueDegrees * PI / HALF_TURN_DEGREES
    val a = chroma * cos(hue).toFloat()
    val b = chroma * sin(hue).toFloat()
    return Color(lightness, a, b, 1f, ColorSpaces.Oklab).convert(ColorSpaces.Srgb)
}

private fun glowOf(kind: LevelKind): Color = when (kind) {
    LevelKind.WARM_LAMP -> WarmGlow
    LevelKind.NEUTRAL_LAMP -> NeutralGlow
    LevelKind.CURTAIN -> HelixText
}

/** One bar as it is drawn. [tick] is the level that the house still reports while a command is on its way. */
@Immutable
private data class LevelLook(
    val name: String,
    val icon: ImageVector,
    val percent: Int,
    val tick: Int?,
    val text: String,
    val fill: Color,
    val glow: Color,
    val toggleLabel: String?,
    val on: Boolean = percent > 0,
    val dimmable: Boolean = true,
    val answers: Boolean = true,
)

@Composable
internal fun LevelTile(view: HouseView, tile: HouseTile.Level) {
    val percent = view.state.shownPercent(tile)
    val failed = view.state.hasFailed(tile.id)
    val curtain = tile.kind == LevelKind.CURTAIN
    val toggle = when {
        curtain -> if (percent > 0) "Close" else "Open"
        else -> if (percent > 0) "Turn off" else "Turn on"
    }
    val look = LevelLook(
        name = tile.name,
        icon = if (curtain) HelixIcons.Curtain else HelixIcons.Lamp,
        percent = percent,
        tick = tile.percent.takeIf { tile.answers && it != percent },
        text = levelText(tile, percent),
        fill = fillOf(tile.kind, percent),
        glow = glowOf(tile.kind),
        // One that does not answer cannot be pressed, so its icon says nothing.
        toggleLabel = if (tile.answers) "$toggle ${tile.name}" else null,
        dimmable = tile.dimmable,
        answers = tile.answers,
    )
    LevelBar(
        look = look,
        quiet = view.quiet && !failed,
        onToggle = { view.house.lights.toggle(tile.id) },
        onSet = { view.house.lights.set(tile.id, it) },
        note = {
            tile.note?.let { SmallText(it) }
            if (failed) DidNotChangeText()
        },
    ) { if (failed) RetryButton(view, tile.id, tile.name) }
}

/** Stands for the lamps of a room. What one lamp does not follow is told on that lamp. */
@Composable
internal fun AllLightsTile(view: HouseView, room: HouseRoom, all: AllLights) {
    val look = LevelLook(
        name = "All lights",
        icon = HelixIcons.AllLights,
        percent = all.percent,
        tick = all.tick,
        text = if (all.percent > 0) "${all.percent}%" else if (all.on) "On" else "Off",
        fill = PlainFill,
        glow = HelixText,
        toggleLabel = if (all.on) "Turn off all lights" else "Turn on all lights",
        on = all.on,
    )
    LevelBar(
        look = look,
        quiet = view.quiet,
        onToggle = { view.house.lights.toggleAll(room.id) },
        onSet = { view.house.lights.setAll(room.id, it) },
    )
}

@Composable
private fun LevelBar(
    look: LevelLook,
    quiet: Boolean,
    onToggle: () -> Unit,
    onSet: (Int) -> Unit,
    note: @Composable () -> Unit = {},
    trailing: @Composable () -> Unit = {},
) {
    val reduced = rememberReducedMotion()
    val level by animateFloatAsState(
        targetValue = look.percent / PERCENT,
        animationSpec = if (reduced) snap() else tween(durationMillis = BAR_MS),
        label = "houseLevel",
    )
    val drag = remember { DragWatch() }
    val container = if (quiet && !look.on) Color.Transparent else HelixTile
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .watchDrags(drag)
            .helixItem(helixItemColors(selected = false, idleContainer = container), RoundedCornerShape(CornerLarge))
            .drawBehind {
                if (level > 0f) drawRect(look.fill, size = Size(barX(level), size.height))
                look.tick?.let { barLine(barX(it / PERCENT), HelixText.copy(alpha = TICK_ALPHA)) }
            }
            .then(if (look.answers) Modifier else Modifier.alpha(NO_ANSWER_ALPHA)),
    ) {
        // Under the row: the text on top of it takes no clicks. The icon and Retry do, for themselves.
        if (look.answers) {
            val area = Modifier.matchParentSize().padding(start = BarStart)
            if (look.dimmable) {
                BarInput(look, { if (!drag.dragged) onSet(it) }, area)
            } else {
                SwitchInput(look, { if (!drag.dragged) onToggle() }, area)
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = HouseTileHeight).padding(start = 4.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(
                onClick = { if (!drag.dragged) onToggle() },
                enabled = look.answers,
                modifier = Modifier
                    .size(DockTouchTarget)
                    .then(if (look.answers) Modifier else Modifier.clearAndSetSemantics {}),
            ) {
                val tint = if (look.on) look.glow else helixItemColors(selected = false).secondary
                Icon(look.icon, contentDescription = look.toggleLabel, tint = tint, modifier = Modifier.size(20.dp))
            }
            TileParts(text = { TileName(look.name, note = note) }, modifier = Modifier.weight(1f)) {
                Text(
                    look.text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = HelixText,
                    modifier = Modifier.padding(top = 4.dp, end = 12.dp, bottom = 4.dp),
                )
                trailing()
            }
        }
    }
}

/**
 * Sets the level at the place of a click, with a line under the cursor that shows where that is. Turning the wheel or
 * scrolling the list over it does nothing to the level, and a drag is no click ([watchDrags]).
 */
@Composable
private fun BarInput(look: LevelLook, onSet: (Int) -> Unit, modifier: Modifier) {
    var cursorX by remember { mutableStateOf<Float?>(null) }
    val currentOnSet by rememberUpdatedState(onSet)
    Box(
        modifier = modifier
            .semantics {
                contentDescription = look.name
                stateDescription = look.text
                progressBarRangeInfo = ProgressBarRangeInfo(look.percent / PERCENT, 0f..1f)
                setProgress { target ->
                    currentOnSet(levelStep(target * PERCENT))
                    true
                }
            }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.first()
                        val over = change.type == PointerType.Mouse && event.type != PointerEventType.Exit
                        cursorX = change.position.x.takeIf { over }
                    }
                }
            }
            .pointerInput(Unit) {
                detectTapGestures { place -> currentOnSet(levelStep(place.x * PERCENT / size.width)) }
            }
            .drawBehind { cursorX?.let { barLine(it.coerceIn(0f, size.width), HelixText) } },
    )
}

/** A lamp that is only on or off: a click anywhere switches it. */
@Composable
private fun SwitchInput(look: LevelLook, onToggle: () -> Unit, modifier: Modifier) = Box(
    modifier = modifier
        .clickable(role = Role.Switch, onClick = onToggle)
        .semantics {
            contentDescription = look.name
            stateDescription = look.text
        },
)

private fun DrawScope.barX(level: Float): Float = BarStart.toPx() + (size.width - BarStart.toPx()) * level

private fun DrawScope.barLine(x: Float, color: Color) {
    val inset = BarLineInset.toPx()
    drawLine(color, Offset(x, inset), Offset(x, size.height - inset), strokeWidth = BarLine.toPx())
}
