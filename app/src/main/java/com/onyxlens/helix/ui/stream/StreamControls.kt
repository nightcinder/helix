package com.onyxlens.helix.ui.stream

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.core.model.ClipboardSource
import com.onyxlens.helix.core.model.ClipboardSyncState
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.ui.cockpit.DockActionButton
import com.onyxlens.helix.ui.cockpit.DockRow
import com.onyxlens.helix.ui.parts.HelixMenu
import com.onyxlens.helix.ui.parts.HelixMenuItem
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import com.onyxlens.helix.ui.theme.CornerMedium
import com.onyxlens.helix.ui.theme.HelixError
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import com.onyxlens.helix.ui.workspace.span
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay

/** True while the picture runs in Helix. */
internal fun isInAppStreaming(state: StreamConnectionState): Boolean =
    state.status == StreamConnectionStatus.Connected && state.activeTransport.inApp

/**
 * True from the first press on Connect until the stream ends, also while it pairs or reconnects. Another PC cannot be
 * picked then: the session would go on under the wrong name.
 */
internal fun isStreamUnderWay(state: StreamConnectionState): Boolean = when (state.status) {
    StreamConnectionStatus.Connecting, StreamConnectionStatus.Pairing, StreamConnectionStatus.Reconnecting -> true
    else -> isInAppStreaming(state)
}

/** Which streaming controls the header shows for an active in-app stream. */
data class StreamControlsVisibility(val keys: Boolean, val clipboard: Boolean, val disconnect: Boolean) {
    val any: Boolean get() = keys || clipboard || disconnect
}

internal fun streamControlsVisibility(state: StreamConnectionState): StreamControlsVisibility {
    val streaming = isInAppStreaming(state)
    return StreamControlsVisibility(keys = streaming, clipboard = streaming, disconnect = streaming)
}

enum class KeysAction { WIN, ALT_TAB, CTRL_SHIFT_ESC, KEYBOARD }

data class KeysEntry(val action: KeysAction, val label: String)

/** Keys menu rows in display order; the first one toggles the soft keyboard. */
internal fun keysMenuEntries(keyboardShown: Boolean): List<KeysEntry> = listOf(
    KeysEntry(KeysAction.KEYBOARD, if (keyboardShown) "Hide keyboard" else "Keyboard"),
    KeysEntry(KeysAction.WIN, "Windows key"),
    KeysEntry(KeysAction.ALT_TAB, "Alt + Tab"),
    KeysEntry(KeysAction.CTRL_SHIFT_ESC, "Ctrl + Shift + Esc"),
)

enum class ClipboardAction { COPY_FROM_PC, SEND_TO_PC }

data class ClipboardEntry(val action: ClipboardAction, val label: String)

internal fun clipboardMenuEntries(): List<ClipboardEntry> = listOf(
    ClipboardEntry(ClipboardAction.COPY_FROM_PC, "Copy from PC"),
    ClipboardEntry(ClipboardAction.SEND_TO_PC, "Send to PC"),
)

/** The last clipboard result as one line (error first), or null when nothing has been synced yet. */
data class ClipboardStatusLine(val text: String, val isError: Boolean)

private const val CLIPBOARD_AGE_TICK_MS = 30_000L

internal fun clipboardStatusLine(
    state: ClipboardSyncState,
    nowMs: Long = System.currentTimeMillis(),
): ClipboardStatusLine? = when {
    state.lastError != null -> ClipboardStatusLine(state.lastError, isError = true)
    state.lastSyncEpochMs > 0L -> {
        val prefix = if (state.lastSource == ClipboardSource.HOST_REMOTE) "Copied from PC" else "Sent to PC"
        val ageSeconds = TimeUnit.MILLISECONDS.toSeconds((nowMs - state.lastSyncEpochMs).coerceAtLeast(0L))
        val age = if (ageSeconds < TimeUnit.MINUTES.toSeconds(1)) "just now" else "${span(ageSeconds)} ago"
        ClipboardStatusLine("$prefix $age", isError = false)
    }
    else -> null
}

@Immutable
private data class StreamControlsSlice(
    val streamState: StreamConnectionState,
    val keyboardRequested: Boolean,
    val clipboardState: ClipboardSyncState,
)

/** How one control looks: an item of the dock, or an icon over its name on the phone. */
private typealias ControlButton = @Composable (icon: ImageVector, label: String, onClick: () -> Unit) -> Unit

/**
 * The streaming HUD that lives in the header while a stream runs: Keys menu, Clipboard menu, Disconnect. Nothing is
 * drawn over the video, so all four desktop corners stay clear. [compact] hides the text labels (phone, tight headers).
 */
@Composable
fun StreamControls(
    viewModel: StreamViewModel,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val slice by viewModel.uiState.collectSliceWithLifecycle {
        StreamControlsSlice(it.streamState, it.keyboardRequested, it.clipboardState)
    }
    val visible = streamControlsVisibility(slice.streamState)
    if (!visible.any) return
    val button: ControlButton = { icon, label, onClick -> DockActionButton(icon, label, onClick, compact) }
    DockRow(modifier = modifier) {
        if (visible.keys) {
            KeysControl(viewModel, keysMenuEntries(slice.keyboardRequested), HelixIcons.Keyboard, button)
        }
        if (visible.clipboard) ClipboardControl(viewModel, slice.clipboardState, button)
        if (visible.disconnect) {
            DockActionButton(
                icon = HelixIcons.Stop,
                label = "Disconnect",
                onClick = viewModel::disconnect,
                compact = compact,
                containerColor = MaterialTheme.colorScheme.surfaceBright,
            )
        }
    }
}

/** The same controls on a phone. There the keyboard is used all the time, so it has a button of its own. */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
internal fun PhoneStreamControls(viewModel: StreamViewModel, modifier: Modifier = Modifier) {
    val slice by viewModel.uiState.collectSliceWithLifecycle {
        StreamControlsSlice(it.streamState, it.keyboardRequested, it.clipboardState)
    }
    if (!isInAppStreaming(slice.streamState)) return
    val keyboard = if (slice.keyboardRequested) "Hide keyboard" else "Keyboard"
    val button: ControlButton = { icon, label, onClick -> PhoneControl(icon, label, onClick) }
    Row(modifier = modifier.fillMaxWidth()) {
        Box(Modifier.weight(1f)) {
            PhoneControl(HelixIcons.Keyboard, "Keyboard", viewModel::toggleKeyboard, description = keyboard)
        }
        Box(Modifier.weight(1f)) {
            val entries = keysMenuEntries(keyboardShown = false).filter { it.action != KeysAction.KEYBOARD }
            // Next to a Keyboard button this one needs a picture of its own.
            KeysControl(viewModel, entries, HelixIcons.Swap, button)
        }
        Box(Modifier.weight(1f)) { ClipboardControl(viewModel, slice.clipboardState, button) }
        Box(Modifier.weight(1f)) { PhoneControl(HelixIcons.Power, "End", viewModel::disconnect) }
    }
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun PhoneControl(icon: ImageVector, label: String, onClick: () -> Unit, description: String = label) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(CornerMedium))
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp)
            .semantics { contentDescription = description },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        Icon(icon, contentDescription = null, tint = HelixText, modifier = Modifier.size(20.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = HelixText, maxLines = 1)
    }
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun KeysControl(
    viewModel: StreamViewModel,
    entries: List<KeysEntry>,
    icon: ImageVector,
    button: ControlButton,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        button(icon, "Keys") { open = true }
        HelixMenu(expanded = open, onDismiss = { open = false }) {
            entries.forEach { entry ->
                HelixMenuItem(
                    label = entry.label,
                    onClick = {
                        open = false
                        when (entry.action) {
                            KeysAction.WIN -> StreamShortcuts.sendWin(viewModel::sendInput)
                            KeysAction.ALT_TAB -> StreamShortcuts.sendAltTab(viewModel::sendInput)
                            KeysAction.CTRL_SHIFT_ESC -> StreamShortcuts.sendCtrlShiftEsc(viewModel::sendInput)
                            KeysAction.KEYBOARD -> viewModel.toggleKeyboard()
                        }
                    },
                )
            }
        }
    }
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun ClipboardControl(viewModel: StreamViewModel, state: ClipboardSyncState, button: ControlButton) {
    var open by remember { mutableStateOf(false) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.lastSyncEpochMs) { nowMs = System.currentTimeMillis() }
    LaunchedEffect(open) {
        if (!open) return@LaunchedEffect
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(CLIPBOARD_AGE_TICK_MS)
        }
    }
    val status = clipboardStatusLine(state, nowMs)
    Box {
        button(HelixIcons.Clipboard, "Clipboard") { open = true }
        HelixMenu(expanded = open, onDismiss = { open = false }) {
            clipboardMenuEntries().forEach { entry ->
                HelixMenuItem(
                    label = entry.label,
                    onClick = {
                        open = false
                        when (entry.action) {
                            ClipboardAction.COPY_FROM_PC -> viewModel.pullClipboard()
                            ClipboardAction.SEND_TO_PC -> viewModel.pushLocalClipboard()
                        }
                    },
                )
            }
            if (status != null) {
                Text(
                    text = status.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (status.isError) HelixError else HelixTextSecondary,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
    }
}
