package com.onyxlens.helix.ui.stream

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.core.model.ClipboardSource
import com.onyxlens.helix.core.model.ClipboardSyncState
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.ui.cockpit.DockActionButton
import com.onyxlens.helix.ui.parts.HelixMenu
import com.onyxlens.helix.ui.parts.HelixMenuItem
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import com.onyxlens.helix.ui.theme.HelixIcons

/** True while the in-app (Moonlight) stream is running; an Artemis hand-off has no video or input of its own here. */
internal fun isInAppStreaming(state: StreamConnectionState): Boolean =
    state.status == StreamConnectionStatus.Connected && state.activeTransport.inApp

/**
 * True from the first press on Connect until the stream ends, also while it pairs or reconnects. Another PC cannot be
 * picked then: the session would go on under the wrong name. An Artemis hand-off is over once Artemis has it.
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

/** Keys menu rows in display order; the last one toggles the soft keyboard. */
internal fun keysMenuEntries(keyboardShown: Boolean): List<KeysEntry> = listOf(
    KeysEntry(KeysAction.WIN, "Win"),
    KeysEntry(KeysAction.ALT_TAB, "Alt+Tab"),
    KeysEntry(KeysAction.CTRL_SHIFT_ESC, "Ctrl+Shift+Esc"),
    KeysEntry(KeysAction.KEYBOARD, if (keyboardShown) "Hide keyboard" else "Keyboard"),
)

enum class ClipboardAction { COPY_FROM_PC, SEND_TO_PC }

data class ClipboardEntry(val action: ClipboardAction, val label: String)

internal fun clipboardMenuEntries(): List<ClipboardEntry> = listOf(
    ClipboardEntry(ClipboardAction.COPY_FROM_PC, "Copy from PC"),
    ClipboardEntry(ClipboardAction.SEND_TO_PC, "Send to PC"),
)

/** The last clipboard result as one line (error first), or null when nothing has been synced yet. */
data class ClipboardStatusLine(val text: String, val isError: Boolean)

internal fun clipboardStatusLine(state: ClipboardSyncState): ClipboardStatusLine? = when {
    state.lastError != null -> ClipboardStatusLine(state.lastError, isError = true)
    state.lastSyncEpochMs > 0L -> ClipboardStatusLine(
        if (state.lastSource == ClipboardSource.HOST_REMOTE) "Copied from PC" else "Sent to PC",
        isError = false,
    )
    else -> null
}

@Immutable
private data class StreamControlsSlice(
    val streamState: StreamConnectionState,
    val keyboardRequested: Boolean,
    val clipboardState: ClipboardSyncState,
)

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
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (visible.keys) {
            var open by remember { mutableStateOf(false) }
            Box {
                DockActionButton(HelixIcons.Keyboard, "Keys", { open = true }, compact)
                HelixMenu(expanded = open, onDismiss = { open = false }) {
                    keysMenuEntries(slice.keyboardRequested).forEach { entry ->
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
        if (visible.clipboard) {
            var open by remember { mutableStateOf(false) }
            val status = clipboardStatusLine(slice.clipboardState)
            Box {
                DockActionButton(HelixIcons.Clipboard, "Clipboard", { open = true }, compact)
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
                            style = MaterialTheme.typography.bodySmall,
                            color = if (status.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }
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
