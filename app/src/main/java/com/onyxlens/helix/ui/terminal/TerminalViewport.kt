package com.onyxlens.helix.ui.terminal

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
import androidx.compose.foundation.text.contextmenu.modifier.appendTextContextMenuComponents
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.SelectionState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.onyxlens.helix.ui.parts.HelixMenu
import com.onyxlens.helix.ui.parts.HelixMenuItem
import com.onyxlens.helix.ui.state.TerminalKeysWish
import com.onyxlens.helix.ui.state.TerminalUiState
import com.onyxlens.helix.ui.state.TerminalViewportState
import com.onyxlens.helix.ui.state.TrackRecomposition
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import com.onyxlens.helix.ui.theme.CornerMedium
import com.onyxlens.helix.ui.theme.HelixFormFactor
import com.onyxlens.helix.ui.theme.HelixPanel
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.LocalHelixFormFactor
import kotlinx.coroutines.delay
import kotlin.math.ceil
import kotlinx.coroutines.flow.StateFlow

private val VIEWPORT_FG = HelixText
private val VIEWPORT_BG = HelixPanel
private const val MIN_TERMINAL_COLS = 40
private const val MIN_TERMINAL_ROWS = 10
/** Advance of the platform monospace font per sp of size (0.60), rounded up so a full row never wraps. */
private const val MONO_ADVANCE = 0.61f
private const val PHONE_TEXT_SP = 12
private const val XR_TEXT_SP = 14
private const val TERMINAL_LINE_HEIGHT = 1.3f
private val ViewportPadding = 12.dp
private const val SIZE_SETTLES_MS = 100L

/** 14sp is the floor on the glasses. A phone keeps 12sp: a 412dp portrait screen then fits about 49 columns, not 42. */
internal fun terminalTextSp(formFactor: HelixFormFactor): Int =
    if (formFactor == HelixFormFactor.Phone) PHONE_TEXT_SP else XR_TEXT_SP

/**
 * Columns and rows that fit inside the viewport padding for text of [textPx]. The shell is told this size, so it must
 * match what is drawn. Compose rounds each line up to a whole pixel, so the rows count does too.
 */
internal fun terminalGrid(widthPx: Int, heightPx: Int, paddingPx: Float, textPx: Float): Pair<Int, Int> {
    val cols = ((widthPx - 2 * paddingPx) / (textPx * MONO_ADVANCE)).toInt()
    val rows = ((heightPx - 2 * paddingPx) / terminalLinePx(textPx)).toInt()
    return cols.coerceAtLeast(MIN_TERMINAL_COLS) to rows.coerceAtLeast(MIN_TERMINAL_ROWS)
}

/** Compose rounds each line up to a whole pixel. */
internal fun terminalLinePx(textPx: Float): Int = ceil(textPx * TERMINAL_LINE_HEIGHT).toInt()

/**
 * Tells the shell how much fits in what has this modifier. The first size goes out at once, a later one when it stays:
 * a keyboard slides in over many frames.
 */
@Composable
private fun rememberSizeTeller(textSp: Int, onResize: (Int, Int) -> Unit): Modifier {
    val density = LocalDensity.current
    var grid by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var told by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val tell by rememberUpdatedState(onResize)
    LaunchedEffect(grid) {
        val now = grid
        if (now != null && now != told) {
            if (told != null) delay(SIZE_SETTLES_MS)
            tell(now.first, now.second)
            told = now
        }
    }
    return Modifier.onSizeChanged { size ->
        grid = with(density) { terminalGrid(size.width, size.height, ViewportPadding.toPx(), textSp.sp.toPx()) }
    }
}

/** Runs [take] once when somebody asked for this session. Without a [wish] something else is there to take the keys. */
@Suppress("FunctionNaming")
@Composable
internal fun TakeTheKeys(wish: TerminalKeysWish?, tabId: String? = null, take: () -> Unit) {
    LaunchedEffect(wish, wish?.asked, wish?.forTabId, tabId) {
        if (wish?.take(tabId) == true) take()
    }
}

/** Where the viewport sends what the user does in it. */
internal class TerminalViewportInput(
    val onSendText: (String) -> Unit,
    val onSendRaw: (String) -> Unit,
    val onHardwareKey: (String) -> Unit,
    val onPaste: (String) -> Unit,
    val onResize: (Int, Int) -> Unit,
)

@Suppress("FunctionNaming", "LongParameterList")
@Composable
internal fun TerminalViewport(
    uiStateFlow: StateFlow<TerminalUiState>,
    selectionState: SelectionState,
    input: TerminalViewportInput,
    modifier: Modifier = Modifier,
    keysWish: TerminalKeysWish? = null,
    tabId: String? = null,
) {
    TrackRecomposition("TerminalViewport")
    val viewportState by uiStateFlow.collectSliceWithLifecycle { it.toViewportState() }
    val hasActiveTab = viewportState.hasActiveTab
    val viewportFocusRequester = remember { FocusRequester() }
    val currentInput by rememberUpdatedState(input)
    val imeController = remember {
        TerminalImeInputController(
            onSendText = { currentInput.onSendText(it) },
            onSendRaw = { currentInput.onSendRaw(it) },
        )
    }
    val textInputState = rememberTerminalTextInputState()
    val scrollState = rememberScrollState()
    val activeSnapshot = viewportState.activeSnapshot
    var cursorLine by remember { mutableStateOf<IntRange?>(null) }
    StayAtThePrompt(activeSnapshot, scrollState, cursorLine = { cursorLine })

    val textSp = terminalTextSp(LocalHelixFormFactor.current)
    val sizeTeller = rememberSizeTeller(textSp, input.onResize)
    val takeKeys = {
        textInputState.requestKeyboard()
        viewportFocusRequester.requestFocus()
        Unit
    }
    TakeTheKeys(keysWish, tabId, takeKeys)
    Card(
        modifier = modifier
            // Isolate terminal output & scroll repaints into their own render layer (RepaintBoundary equivalent).
            .graphicsLayer()
            .focusRequester(viewportFocusRequester)
            .terminalTextInput(controller = imeController, state = textInputState, enabled = hasActiveTab)
            .focusable()
            .onPreviewKeyEvent { keyEvent ->
                val encoded = mapHardwareKeyEventToVt100(keyEvent)
                if (encoded != null) input.onHardwareKey(encoded)
                encoded != null
            }
            .then(sizeTeller),
        colors = CardDefaults.cardColors(containerColor = VIEWPORT_BG),
        shape = RoundedCornerShape(CornerMedium),
    ) {
        TerminalViewportBody(
            state = viewportState,
            scrollState = scrollState,
            selectionState = selectionState,
            onTap = {
                if (hasActiveTab) {
                    if (selectionState.selectedTexts.isNotEmpty()) {
                        selectionState.clear()
                    } else {
                        takeKeys()
                    }
                }
            },
            onPaste = input.onPaste,
            onCursorLine = { cursorLine = it },
        )
    }
}

@Suppress("FunctionNaming", "LongParameterList")
@Composable
private fun TerminalViewportBody(
    state: TerminalViewportState,
    scrollState: ScrollState,
    selectionState: SelectionState,
    onTap: () -> Unit,
    onPaste: (String) -> Unit,
    onCursorLine: (IntRange) -> Unit,
) {
    val density = LocalDensity.current
    var viewportContentHeightPx by remember { mutableIntStateOf(0) }
    val textSize = terminalTextSp(LocalHelixFormFactor.current)
    val terminalTextStyle = MaterialTheme.typography.bodySmall.copy(
        fontFamily = FontFamily.Monospace,
        fontSize = textSize.sp,
        lineHeight = (textSize * TERMINAL_LINE_HEIGHT).sp,
    )

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            // Around the padding, so that the edge of the terminal takes a tap too.
            .pointerInput(state.hasActiveTab) {
                if (!state.hasActiveTab) return@pointerInput
                detectTapGestures(onTap = { onTap() })
            },
    ) {
        val lineDp = with(density) { terminalLinePx(textSize.sp.toPx()).toDp() }
        val verticalPadding = ((maxHeight - lineDp) / 2).coerceIn(0.dp, ViewportPadding)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = ViewportPadding, vertical = verticalPadding)
                .onSizeChanged { viewportContentHeightPx = it.height }
                .verticalScroll(scrollState),
        ) {
            val fullHeightDp = with(density) { viewportContentHeightPx.coerceAtLeast(1).toDp() }
            if (state.hasActiveTab) {
                val activeSnapshot = state.activeSnapshot
                val annotated = state.activeRenderedSnapshot ?: remember(activeSnapshot) {
                    activeSnapshot?.let {
                        buildTerminalAnnotatedString(
                            snapshot = it,
                            isAlternateScreen = it.isAlternateScreen,
                            showCursor = true,
                        )
                    }
                }
                val rendered = annotated?.takeIf { !(it.isEmpty() && activeSnapshot?.visibleText.isNullOrBlank()) }
                TerminalSessionTextArea(
                    rendered = rendered,
                    viewportHeightPx = viewportContentHeightPx,
                    fullHeightDp = fullHeightDp,
                    textStyle = terminalTextStyle,
                    selectionState = selectionState,
                    onTap = onTap,
                    onPaste = onPaste,
                    onTextLayout = { text ->
                        activeSnapshot?.let { onCursorLine(text.lineAt(cursorOffset(text.layoutInput.text.text, it))) }
                    },
                    emptyText = if (state.isConnected) "Connected. The shell has not sent anything yet." else "",
                )
            }
        }
    }
}

@Suppress("FunctionNaming", "LongParameterList")
@Composable
private fun TerminalSessionTextArea(
    rendered: AnnotatedString?,
    viewportHeightPx: Int,
    fullHeightDp: Dp,
    textStyle: TextStyle,
    selectionState: SelectionState,
    onTap: () -> Unit,
    onPaste: (String) -> Unit,
    onTextLayout: (TextLayoutResult) -> Unit,
    emptyText: String,
) {
    val density = LocalDensity.current
    val pasteLabel = stringResource(android.R.string.paste)
    var textHeightPx by remember { mutableIntStateOf(0) }

    if (rendered == null) {
        TerminalEmptySpaceArea(
            heightDp = fullHeightDp,
            pasteLabel = pasteLabel,
            canSelectAll = false,
            onTap = onTap,
            onPaste = onPaste,
            onSelectAll = {},
        ) {
            Text(emptyText, color = VIEWPORT_FG, style = textStyle)
        }
        return
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        TerminalSelectableText(
            rendered = rendered,
            textStyle = textStyle,
            pasteLabel = pasteLabel,
            selectionState = selectionState,
            onPaste = onPaste,
            onTextHeightMeasured = { textHeightPx = it },
            onTextLayout = onTextLayout,
        )

        val remainingHeightDp = with(density) { (viewportHeightPx - textHeightPx).coerceAtLeast(0).toDp() }
        if (remainingHeightDp > 0.dp) {
            TerminalEmptySpaceArea(
                heightDp = remainingHeightDp,
                pasteLabel = pasteLabel,
                canSelectAll = rendered.isNotEmpty(),
                onTap = onTap,
                onPaste = onPaste,
                onSelectAll = { selectionState.selectAll() },
            )
        }
    }
}

@Suppress("FunctionNaming", "LongParameterList")
@Composable
private fun TerminalSelectableText(
    rendered: AnnotatedString,
    textStyle: TextStyle,
    pasteLabel: String,
    selectionState: SelectionState,
    onPaste: (String) -> Unit,
    onTextHeightMeasured: (Int) -> Unit,
    onTextLayout: (TextLayoutResult) -> Unit,
) {
    val context = LocalContext.current
    SelectionContainer(
        state = selectionState,
        modifier = Modifier
            .fillMaxWidth()
            .appendTextContextMenuComponents {
                if (hasClipboardContent(context)) {
                    item(key = TextContextMenuKeys.PasteKey, label = pasteLabel) {
                        readClipboardText(context)?.takeIf { it.isNotEmpty() }?.let(onPaste)
                        close()
                    }
                }
            },
    ) {
        Text(
            text = rendered,
            color = VIEWPORT_FG,
            style = textStyle,
            onTextLayout = onTextLayout,
            modifier = Modifier.fillMaxWidth().onSizeChanged { onTextHeightMeasured(it.height) },
        )
    }
}

@Suppress("FunctionNaming", "LongParameterList")
@Composable
private fun TerminalEmptySpaceArea(
    heightDp: Dp,
    pasteLabel: String,
    canSelectAll: Boolean,
    onTap: () -> Unit,
    onPaste: (String) -> Unit,
    onSelectAll: () -> Unit,
    content: @Composable () -> Unit = {},
) {
    val context = LocalContext.current
    val currentOnTap by rememberUpdatedState(onTap)
    var showMenu by remember { mutableStateOf(false) }
    var menuOffset by remember { mutableStateOf(Offset.Zero) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(heightDp)
            .pointerInput(canSelectAll) {
                // It takes every press, so the tap that gives the terminal the keyboard is its job as well.
                detectTapGestures(
                    onTap = { currentOnTap() },
                    onLongPress = { offset ->
                        if (hasClipboardContent(context) || canSelectAll) {
                            menuOffset = offset
                            showMenu = true
                        }
                    },
                )
            },
    ) {
        content()
        Box(
            modifier = Modifier
                .offset { IntOffset(menuOffset.x.toInt(), menuOffset.y.toInt()) }
                .size(1.dp),
        ) {
            HelixMenu(expanded = showMenu, onDismiss = { showMenu = false }) {
                if (hasClipboardContent(context)) {
                    HelixMenuItem(
                        label = pasteLabel,
                        onClick = {
                            showMenu = false
                            readClipboardText(context)?.takeIf { it.isNotEmpty() }?.let(onPaste)
                        },
                    )
                }
                if (canSelectAll) {
                    HelixMenuItem(
                        label = "Select all",
                        onClick = {
                            showMenu = false
                            onSelectAll()
                        },
                    )
                }
            }
        }
    }
}
