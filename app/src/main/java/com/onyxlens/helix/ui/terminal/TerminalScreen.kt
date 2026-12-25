package com.onyxlens.helix.ui.terminal

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.rememberSelectionState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.core.model.TerminalConnectionState
import com.onyxlens.helix.core.model.TerminalTabState
import com.onyxlens.helix.terminal.Vt100KeyEncoder
import com.onyxlens.helix.terminal.Vt100SpecialKey
import com.onyxlens.helix.ui.state.PasteOutcome
import com.onyxlens.helix.ui.state.TerminalChromeState
import com.onyxlens.helix.ui.state.TerminalKeysWish
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.TrackRecomposition
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import com.onyxlens.helix.ui.theme.HelixPanel
import com.onyxlens.helix.ui.theme.HelixTextSecondary

/** Between the parts under the terminal. */
internal val PartSpace = 8.dp
private val VeryLowHeight = 280.dp
private val LowHeight = 360.dp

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

/**
 * One terminal: its screen, what is wrong with the connection, the field to write in and the bar. Without a
 * session it only says so, because the hosts to open are the caller's.
 */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
fun TerminalScreen(
    viewModel: TerminalViewModel,
    modifier: Modifier = Modifier,
    showTabBar: Boolean = true,
) {
    TrackRecomposition("TerminalScreen")
    val chrome by viewModel.uiState.collectSliceWithLifecycle { it.toChromeState() }
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(HelixPanel)
            .clipToBounds(),
    ) {
        TerminalColumn(
            viewModel = viewModel,
            chrome = chrome,
            showTabBar = showTabBar,
            modifier = Modifier.fillMaxSize().padding(PartSpace),
        )
    }
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun TerminalColumn(
    viewModel: TerminalViewModel,
    chrome: TerminalChromeState,
    showTabBar: Boolean,
    modifier: Modifier,
) {
    val tab = chrome.activeTab
    Column(modifier = modifier) {
        if (showTabBar && tab != null) {
            TerminalTabBar(
                tabs = chrome.tabs,
                activeTabId = tab.id,
                isAlternateScreen = chrome.isAlternateScreen,
                onSelectTab = viewModel::selectTab,
                onCloseTab = viewModel::closeTab,
                modifier = Modifier.padding(bottom = PartSpace),
            )
        }
        if (tab == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "No terminal is open. Open one from a host.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = HelixTextSecondary,
                )
            }
        } else {
            BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
                TerminalSession(viewModel, tab, maxHeight)
            }
        }
    }
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun TerminalSession(
    viewModel: TerminalViewModel,
    tab: TerminalTabState,
    availableHeight: Dp,
) {
    val draft = viewModel.drafts.textOf(tab.id)
    val writing = viewModel.drafts.fieldOpen
    val notice = terminalNotice(tab, slow = rememberSlowConnect(tab), unsent = writing && draft.isNotBlank())
    val onAction: (TerminalAction) -> Unit = { action ->
        when (action) {
            TerminalAction.RECONNECT -> viewModel.reconnect()
            TerminalAction.SIGN_IN -> viewModel.signInAgain()
        }
    }
    if (notice != null && notice.locked) {
        LockedSession(tab.id, notice, viewModel.keysWish, onAction, Modifier.fillMaxSize())
        return
    }
    val connected = tab.state == TerminalConnectionState.Connected
    val inView = rememberInView(tab.id)
    val context = LocalContext.current
    Column(modifier = Modifier.fillMaxSize()) {
        TerminalViewport(
            uiStateFlow = viewModel.uiState,
            inView = inView,
            input = remember(viewModel) { viewportInput(viewModel) },
            modifier = Modifier.fillMaxWidth().weight(1f)
                .onFocusChanged { viewModel.keysWish.isInTerminal = it.hasFocus },
            // While the field is open that is where somebody writes.
            keysWish = viewModel.keysWish.takeIf { !writing },
            tabId = tab.id,
        )
        notice?.let {
            TerminalNoticeRow(
                notice = it,
                onAction = onAction,
                compact = availableHeight < VeryLowHeight,
            )
        }
        if (writing) {
            // Its undo history belongs to one session, or Ctrl+Z would bring the text of another one here.
            key(tab.id) {
                TerminalWriteField(
                    text = draft,
                    canSend = connected,
                    onChange = { viewModel.drafts.write(tab.id, it) },
                    onSend = viewModel::sendDraft,
                    keysWish = viewModel.keysWish,
                    tabId = tab.id,
                    maxLines = writeFieldMaxLines(availableHeight, hasNotice = notice != null),
                    modifier = Modifier.padding(top = PartSpace),
                )
            }
        }
        TerminalKeyBar(
            state = TerminalKeyBarState(writing = writing, connected = connected),
            actions = TerminalKeyBarActions(
                onWrite = viewModel::toggleField,
                onCopyPressed = inView::copyPressed,
                onCopy = { copyToClipboard(context, inView.textToCopy()) },
                onPaste = { pasteInto(viewModel, context, it) },
                onTmux = viewModel::attachTmux,
            ),
        )
    }
}

/** What is selected belongs to one session, or Copy would take it from the one that was in front before. */
@Composable
private fun rememberInView(tabId: String): TerminalInView {
    val scroll = rememberScrollState()
    return key(tabId) {
        val selection = rememberSelectionState()
        remember(scroll) { TerminalInView(selection, scroll) }
    }
}

private fun writeFieldMaxLines(availableHeight: Dp, hasNotice: Boolean): Int = when {
    availableHeight < VeryLowHeight || (availableHeight < LowHeight && hasNotice) -> 1
    availableHeight < LowHeight -> 2
    else -> WRITE_MAX_LINES
}

private fun viewportInput(viewModel: TerminalViewModel) = TerminalViewportInput(
    onSendText = { if (!viewModel.keepForTheField(it)) viewModel.sendInput(it) },
    onSendRaw = { if (!viewModel.keepForTheField(it)) viewModel.sendRawInput(it) },
    onHardwareKey = { encoded -> if (!viewModel.keepForTheField(encoded)) viewModel.sendRawInput(encoded) },
    onPaste = viewModel::pasteText,
    onResize = viewModel::resize,
)

/**
 * There is no terminal here that could take the keyboard. After Sign in again the page keeps it for the session, and
 * gives that up as soon as somebody goes elsewhere: a key that opens later must not take the keyboard from there.
 */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun LockedSession(
    tabId: String,
    notice: TerminalNotice,
    keysWish: TerminalKeysWish,
    onAction: (TerminalAction) -> Unit,
    modifier: Modifier,
) {
    val page = remember { FocusRequester() }
    var signingIn by remember(tabId) { mutableStateOf(false) }
    LaunchedEffect(keysWish.asked, tabId) { if (!signingIn) keysWish.drop() }
    Box(
        modifier = modifier
            .focusProperties {
                onExit = {
                    signingIn = false
                    keysWish.drop()
                }
            }
            .focusGroup(),
    ) {
        TerminalLockedPage(
            notice = notice,
            onAction = {
                signingIn = true
                onAction(it)
                page.requestFocus()
            },
            modifier = Modifier.focusRequester(page).focusable(),
        )
    }
}

private fun pasteInto(viewModel: TerminalViewModel, context: Context, onOutcome: (PasteOutcome) -> Unit) {
    val text = readClipboardText(context)?.takeIf { it.isNotEmpty() }
    if (text == null) {
        onOutcome(PasteOutcome.NOTHING)
    } else {
        viewModel.pasteAndReport(text, onOutcome)
    }
}
