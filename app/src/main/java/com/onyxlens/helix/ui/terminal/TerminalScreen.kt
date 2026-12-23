package com.onyxlens.helix.ui.terminal

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.onyxlens.helix.core.model.TerminalConnectionState
import com.onyxlens.helix.core.model.TerminalTabState
import com.onyxlens.helix.terminal.Vt100KeyEncoder
import com.onyxlens.helix.terminal.Vt100SpecialKey
import com.onyxlens.helix.ui.cockpit.DockTouchTarget
import com.onyxlens.helix.ui.state.SpecialTerminalKey
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.TrackRecomposition
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import com.onyxlens.helix.ui.theme.CornerLarge
import com.onyxlens.helix.ui.theme.CornerMedium
import com.onyxlens.helix.ui.theme.HelixAction
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixOnAction
import com.onyxlens.helix.ui.theme.HelixPanel
import com.onyxlens.helix.ui.theme.HelixStatus
import com.onyxlens.helix.ui.theme.HelixStatusDot
import com.onyxlens.helix.ui.theme.HelixTile
import com.onyxlens.helix.ui.theme.HelixWarning
import com.onyxlens.helix.ui.theme.helixItemColors

private const val PRINTABLE_ASCII_MIN = 0x20

internal fun mapHardwareKeyEventToVt100(keyEvent: KeyEvent): String? {
    if (keyEvent.type != KeyEventType.KeyDown) return null

    when (keyEvent.key) {
        Key.Escape -> return Vt100SpecialKey.ESC.sequence
        Key.Tab -> return Vt100SpecialKey.TAB.sequence
        Key.Enter, Key.NumPadEnter -> return Vt100SpecialKey.ENTER.sequence
        Key.Backspace -> return Vt100SpecialKey.BACKSPACE.sequence
        Key.Delete -> return Vt100SpecialKey.DELETE.sequence
        Key.Insert -> return Vt100SpecialKey.INSERT.sequence
        Key.DirectionUp -> return Vt100SpecialKey.UP.sequence
        Key.DirectionDown -> return Vt100SpecialKey.DOWN.sequence
        Key.DirectionRight -> return Vt100SpecialKey.RIGHT.sequence
        Key.DirectionLeft -> return Vt100SpecialKey.LEFT.sequence
        Key.MoveHome -> return Vt100SpecialKey.HOME.sequence
        Key.MoveEnd -> return Vt100SpecialKey.END.sequence
        Key.PageUp -> return Vt100SpecialKey.PAGE_UP.sequence
        Key.PageDown -> return Vt100SpecialKey.PAGE_DOWN.sequence
        Key.F1 -> return Vt100SpecialKey.F1.sequence
        Key.F2 -> return Vt100SpecialKey.F2.sequence
        Key.F3 -> return Vt100SpecialKey.F3.sequence
        Key.F4 -> return Vt100SpecialKey.F4.sequence
        Key.F5 -> return Vt100SpecialKey.F5.sequence
        Key.F6 -> return Vt100SpecialKey.F6.sequence
        Key.F7 -> return Vt100SpecialKey.F7.sequence
        Key.F8 -> return Vt100SpecialKey.F8.sequence
        Key.F9 -> return Vt100SpecialKey.F9.sequence
        Key.F10 -> return Vt100SpecialKey.F10.sequence
        Key.F11 -> return Vt100SpecialKey.F11.sequence
        Key.F12 -> return Vt100SpecialKey.F12.sequence
    }

    if (keyEvent.isCtrlPressed || keyEvent.isAltPressed) {
        val baseChar = keyToPrintableChar(keyEvent.key, keyEvent.isShiftPressed)
            ?: keyEvent.utf16CodePoint.takeIf { it in 0x20..0x7E }?.toChar()
        if (baseChar != null) {
            return Vt100KeyEncoder.encodeModifiedInput(
                input = baseChar.toString(),
                ctrlActive = keyEvent.isCtrlPressed,
                altActive = keyEvent.isAltPressed,
            )
        }
    }

    val codePoint = keyEvent.utf16CodePoint
    if (codePoint >= 0x20) {
        return codePoint.toChar().toString()
    }
    return null
}

private fun keyToPrintableChar(key: Key, shiftPressed: Boolean): Char? {
    val ch = when (key) {
        Key.A -> 'a'
        Key.B -> 'b'
        Key.C -> 'c'
        Key.D -> 'd'
        Key.E -> 'e'
        Key.F -> 'f'
        Key.G -> 'g'
        Key.H -> 'h'
        Key.I -> 'i'
        Key.J -> 'j'
        Key.K -> 'k'
        Key.L -> 'l'
        Key.M -> 'm'
        Key.N -> 'n'
        Key.O -> 'o'
        Key.P -> 'p'
        Key.Q -> 'q'
        Key.R -> 'r'
        Key.S -> 's'
        Key.T -> 't'
        Key.U -> 'u'
        Key.V -> 'v'
        Key.W -> 'w'
        Key.X -> 'x'
        Key.Y -> 'y'
        Key.Z -> 'z'
        Key.Spacebar -> ' '
        Key.LeftBracket -> '['
        Key.RightBracket -> ']'
        Key.Backslash -> '\\'
        Key.Slash -> '/'
        else -> null
    } ?: return null
    return if (shiftPressed) ch.uppercaseChar() else ch
}

internal fun shouldApplyUiModifiers(keyEvent: KeyEvent, encoded: String): Boolean =
    !keyEvent.isCtrlPressed &&
        !keyEvent.isAltPressed &&
        encoded.length == 1 &&
        encoded[0].code >= PRINTABLE_ASCII_MIN

@Composable
fun TerminalScreen(
    viewModel: TerminalViewModel,
    modifier: Modifier = Modifier,
    showTabBar: Boolean = true,
    /** Trailing controls on the single tab row (host picker "+", snippets). */
    tabBarActions: @Composable RowScope.() -> Unit = {},
) {
    TrackRecomposition("TerminalScreen")
    var commandInput by remember { mutableStateOf("") }
    // The text field + send button only exist while Compose is on; the key bar is the default input.
    var composeOn by rememberSaveable { mutableStateOf(false) }
    val viewportFocusRequester = remember { FocusRequester() }
    val chromeState by viewModel.uiState.collectSliceWithLifecycle { it.toChromeState() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(HelixPanel)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Multi-tab terminal strip with active OSC window title subtitle support
        if (showTabBar) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Box(modifier = Modifier.weight(1f)) {
                    TerminalTabBar(
                        tabs = chromeState.tabs,
                        activeTabId = chromeState.activeTabId,
                        activeWindowTitle = chromeState.activeTitle,
                        isAlternateScreen = chromeState.isAlternateScreen,
                        onSelectTab = viewModel::selectTab,
                        onCloseTab = viewModel::closeTab,
                    )
                }
                tabBarActions()
            }
        }

        // Monospace terminal viewport with soft/hardware keyboard focus, VT100/xterm styling, and copy/paste
        TerminalViewport(
            uiStateFlow = viewModel.uiState,
            viewportFocusRequester = viewportFocusRequester,
            onSendText = viewModel::sendInput,
            onSendRaw = viewModel::sendRawInput,
            onHardwareKey = { keyEvent, encoded ->
                if (shouldApplyUiModifiers(keyEvent, encoded)) {
                    viewModel.sendInput(encoded)
                } else {
                    viewModel.sendRawInput(encoded)
                }
            },
            onPaste = viewModel::pasteText,
            onResize = viewModel::resize,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        )

        // Quick modifier bar
        TerminalModifierBar(
            isCtrlActive = chromeState.isCtrlActive,
            isAltActive = chromeState.isAltActive,
            onSpecialKey = viewModel::sendSpecialKey,
            composeActive = composeOn,
            onToggleCompose = { composeOn = !composeOn },
        )

        // Command / Input Bar (Compose mode only)
        if (composeOn) Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = commandInput,
                onValueChange = { commandInput = it },
                placeholder = { Text("Enter command or text...", fontSize = 14.sp) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(
                    onSend = {
                        if (commandInput.isNotBlank()) {
                            viewModel.sendInput(commandInput + "\r")
                            commandInput = ""
                        }
                    }
                ),
                shape = RoundedCornerShape(CornerMedium),
            )

            Button(
                onClick = {
                    if (commandInput.isNotBlank()) {
                        viewModel.sendInput(commandInput + "\r")
                        commandInput = ""
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = HelixAction, contentColor = HelixOnAction),
                shape = RoundedCornerShape(CornerMedium),
            ) {
                Icon(HelixIcons.ArrowUp, contentDescription = "Send", modifier = Modifier.size(16.dp))
            }
        }
    }
}

/** How a terminal session looks on its tab. */
internal fun TerminalConnectionState.toHelixStatus(): HelixStatus = when (this) {
    TerminalConnectionState.Connected -> HelixStatus.Healthy
    TerminalConnectionState.Connecting, TerminalConnectionState.Reconnecting -> HelixStatus.Warning
    TerminalConnectionState.DataExpired, TerminalConnectionState.Error -> HelixStatus.Error
    TerminalConnectionState.Disconnected -> HelixStatus.Unknown
}

@Composable
fun TerminalTabBar(
    tabs: List<TerminalTabState>,
    activeTabId: String?,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    activeWindowTitle: String? = null,
    isAlternateScreen: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (tabs.isEmpty()) {
            Text(
                text = "No open sessions",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
        tabs.forEach { tab ->
            val isActive = tab.id == activeTabId
            val colors = helixItemColors(isActive)

            // One compact tab per OPEN session: status dot + host name + close.
            Surface(
                modifier = Modifier
                    .defaultMinSize(minHeight = DockTouchTarget)
                    .clip(RoundedCornerShape(CornerLarge))
                    .selectable(selected = isActive, role = Role.Tab) { onSelectTab(tab.id) },
                color = colors.container,
                shape = RoundedCornerShape(CornerLarge),
                border = colors.edge,
            ) {
                Row(
                    modifier = Modifier.padding(start = 12.dp, end = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    HelixStatusDot(tab.state.toHelixStatus())
                    Text(
                        text = tab.title,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontWeight = FontWeight.Medium,
                        ),
                        color = colors.content,
                        maxLines = 1,
                    )
                    if (isActive && isAlternateScreen) {
                        Text(
                            text = "[ALT]",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 14.sp,
                            ),
                            color = HelixWarning,
                        )
                    }
                    IconButton(
                        onClick = { onCloseTab(tab.id) },
                        modifier = Modifier.size(DockTouchTarget),
                    ) {
                        Icon(
                            HelixIcons.Close,
                            contentDescription = "Close Tab",
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun TerminalModifierBar(
    isCtrlActive: Boolean,
    isAltActive: Boolean,
    onSpecialKey: (SpecialTerminalKey) -> Unit,
    composeActive: Boolean = false,
    onToggleCompose: () -> Unit = {},
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ModifierKeyButton("Tab", onClick = { onSpecialKey(SpecialTerminalKey.TAB) })
        ModifierKeyButton("Ctrl", isActive = isCtrlActive, onClick = { onSpecialKey(SpecialTerminalKey.TOGGLE_CTRL) })
        ModifierKeyButton("Alt", isActive = isAltActive, onClick = { onSpecialKey(SpecialTerminalKey.TOGGLE_ALT) })
        ModifierKeyButton("Esc", onClick = { onSpecialKey(SpecialTerminalKey.ESC) })
        ModifierKeyButton("^C", onClick = { onSpecialKey(SpecialTerminalKey.CTRL_C) })
        ModifierKeyButton("↑", onClick = { onSpecialKey(SpecialTerminalKey.UP) })
        ModifierKeyButton("↓", onClick = { onSpecialKey(SpecialTerminalKey.DOWN) })
        ModifierKeyButton("←", onClick = { onSpecialKey(SpecialTerminalKey.LEFT) })
        ModifierKeyButton("→", onClick = { onSpecialKey(SpecialTerminalKey.RIGHT) })
        ModifierKeyButton("tmux", onClick = { onSpecialKey(SpecialTerminalKey.TMUX_ATTACH) })
        ModifierKeyButton("Compose", isActive = composeActive, onClick = onToggleCompose)
    }
}

/** [isActive] is null for a key that only sends something, so a screen reader does not call it "not selected". */
@Composable
fun ModifierKeyButton(
    label: String,
    isActive: Boolean? = null,
    onClick: () -> Unit,
) {
    val colors = helixItemColors(isActive == true, idleContainer = HelixTile)
    Surface(
        modifier = Modifier
            .defaultMinSize(minHeight = DockTouchTarget)
            .clip(RoundedCornerShape(CornerMedium))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { if (isActive != null) selected = isActive },
        color = colors.container,
        shape = RoundedCornerShape(CornerMedium),
        border = colors.edge,
    ) {
        Box(
            modifier = Modifier.defaultMinSize(minHeight = DockTouchTarget).padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.Medium,
                ),
                color = colors.content,
            )
        }
    }
}
