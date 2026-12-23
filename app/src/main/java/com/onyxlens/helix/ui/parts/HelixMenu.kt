@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.parts

import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.roundToIntRect
import com.onyxlens.helix.ui.theme.CornerLarge
import com.onyxlens.helix.ui.theme.CornerMedium
import com.onyxlens.helix.ui.theme.HelixControl
import com.onyxlens.helix.ui.theme.HelixEdge
import com.onyxlens.helix.ui.theme.HelixError
import com.onyxlens.helix.ui.theme.HelixMotion
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextStrong
import com.onyxlens.helix.ui.theme.rememberReducedMotion

private val MenuGap = 8.dp
private val MenuItemHeight = 56.dp
private const val START_SCALE = 0.94f

/** The menu that is open in one window. */
@Stable
internal class HelixMenuHostState(
    /** A dialog, a sheet or a spatial panel inside the host is a window of its own, with a view of its own. */
    val view: View,
) {
    var open by mutableStateOf<OpenMenu?>(null)
}

@Stable
internal class OpenMenu(
    val anchor: () -> Rect,
    val onDismiss: () -> Unit,
    val content: @Composable ColumnScope.() -> Unit,
)

internal val LocalHelixMenuHost = staticCompositionLocalOf<HelixMenuHostState?> { null }

/**
 * Draws every [HelixMenu] in [content] inside this window. The glasses need it: a popup is a window of its own there,
 * and the cursor only reaches the main one. It goes at the root of a window, so that a menu has room to open.
 */
@Composable
fun HelixMenuHost(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val view = LocalView.current
    val state = remember(view) { HelixMenuHostState(view) }
    var host by remember { mutableStateOf(Rect.Zero) }
    Box(modifier = modifier.onGloballyPositioned { host = it.boundsInRoot() }) {
        CompositionLocalProvider(LocalHelixMenuHost provides state) { content() }
        state.open?.let { menu -> MenuLayer(menu, host) }
    }
}

@Composable
private fun MenuLayer(menu: OpenMenu, host: Rect) {
    BackHandler(onBack = menu.onDismiss)
    val reduced = rememberReducedMotion()
    val shown = remember(menu) { Animatable(0f) }
    LaunchedEffect(menu) { shown.animateTo(1f, tween(HelixMotion.FAST_MS, easing = HelixMotion.StandardEasing)) }
    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                // Any press outside closes the menu and goes no further, as with a system menu.
                .pointerInput(menu) { detectTapGestures(onPress = { menu.onDismiss() }) }
                .semantics {
                    contentDescription = "Close menu"
                    onClick { menu.onDismiss(); true }
                },
        )
        Column(
            modifier = Modifier
                .layout { measurable, constraints ->
                    val margin = MenuGap.roundToPx()
                    val placeable = measurable.measure(
                        constraints.copy(
                            minWidth = 0,
                            minHeight = 0,
                            maxWidth = (constraints.maxWidth - 2 * margin).coerceAtLeast(0),
                            maxHeight = (constraints.maxHeight - 2 * margin).coerceAtLeast(0),
                        ),
                    )
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        val anchor = menu.anchor().translate(-host.left, -host.top).roundToIntRect()
                        val at = menuPosition(
                            anchor = anchor,
                            menu = IntSize(placeable.width, placeable.height),
                            window = IntSize(constraints.maxWidth, constraints.maxHeight),
                            gap = margin,
                        )
                        placeable.place(at)
                    }
                }
                .graphicsLayer {
                    alpha = shown.value
                    val scale = if (reduced) 1f else START_SCALE + (1f - START_SCALE) * shown.value
                    scaleX = scale
                    scaleY = scale
                }
                .clip(RoundedCornerShape(CornerLarge))
                .background(HelixControl)
                .border(HelixEdge.Control, RoundedCornerShape(CornerLarge))
                // The menu itself takes the press, or a press between two rows would close it.
                .pointerInput(Unit) { detectTapGestures { } }
                .semantics {
                    paneTitle = "Menu"
                    dismiss { menu.onDismiss(); true }
                }
                .width(IntrinsicSize.Max)
                .verticalScroll(rememberScrollState())
                .padding(4.dp),
        ) {
            CompositionLocalProvider(LocalContentColor provides HelixText) { menu.content(this@Column) }
        }
    }
}

/**
 * Below the anchor and lined up with its start; lined up with its end or above it when that is where the room is.
 * Never outside [window].
 */
internal fun menuPosition(anchor: IntRect, menu: IntSize, window: IntSize, gap: Int): IntOffset {
    val rightEdge = window.width - gap
    val x = if (anchor.left + menu.width <= rightEdge) anchor.left else anchor.right - menu.width
    val below = anchor.bottom + gap
    val above = anchor.top - gap - menu.height
    val y = if (below + menu.height <= window.height - gap || above < gap) below else above
    return IntOffset(
        x.coerceIn(gap, (rightEdge - menu.width).coerceAtLeast(gap)),
        y.coerceIn(gap, (window.height - gap - menu.height).coerceAtLeast(gap)),
    )
}

/**
 * A menu for the control it is placed next to: put both in one Box. It is drawn inside the window when there is a
 * [HelixMenuHost], and falls back to a popup in windows where a popup works.
 */
@Composable
fun HelixMenu(expanded: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val host = LocalHelixMenuHost.current
    if (host == null || host.view !== LocalView.current) {
        DropdownMenu(expanded = expanded, onDismissRequest = onDismiss, content = content)
        return
    }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    // The parent is the anchor, as it is for a popup.
    Spacer(Modifier.onGloballyPositioned { anchor = it.parentLayoutCoordinates?.boundsInRoot() ?: Rect.Zero })
    val currentDismiss by rememberUpdatedState(onDismiss)
    val currentContent by rememberUpdatedState(content)
    if (expanded) {
        DisposableEffect(host) {
            val menu = OpenMenu(anchor = { anchor }, onDismiss = { currentDismiss() }) { currentContent() }
            host.open?.onDismiss?.invoke()
            host.open = menu
            onDispose { if (host.open === menu) host.open = null }
        }
    }
}

/** One row of a [HelixMenu]. */
@Composable
fun HelixMenuItem(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    detail: String? = null,
    danger: Boolean = false,
    enabled: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .widthIn(min = 180.dp)
            .heightIn(min = MenuItemHeight)
            .clip(RoundedCornerShape(CornerMedium))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(start = 16.dp, end = if (trailing == null) 16.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val color = if (danger) HelixError else HelixText
        if (icon != null) Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (detail != null) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = HelixTextStrong,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailing?.invoke()
    }
}
