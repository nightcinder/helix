package com.onyxlens.helix.ui.terminal

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.text.selection.rememberSelectionState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.onyxlens.helix.terminal.TerminalScreenSnapshot
import com.onyxlens.helix.ui.state.TerminalUiState
import com.onyxlens.helix.ui.state.TrackRecomposition
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import com.onyxlens.helix.ui.theme.CornerMedium
import com.onyxlens.helix.ui.theme.HelixFormFactor
import com.onyxlens.helix.ui.theme.HelixPanel
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.LocalHelixFormFactor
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

private fun hasClipboardContent(context: Context): Boolean =
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.hasPrimaryClip() == true

private fun readClipboardText(context: Context): String? =
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
        ?.primaryClip
        ?.takeIf { it.itemCount > 0 }
        ?.getItemAt(0)
        ?.coerceToText(context)
        ?.toString()

/** 14sp is the floor on the glasses. A phone keeps 12sp: a 412dp portrait screen then fits about 49 columns, not 42. */
internal fun terminalTextSp(formFactor: HelixFormFactor): Int =
    if (formFactor == HelixFormFactor.Phone) PHONE_TEXT_SP else XR_TEXT_SP

/**
 * Columns and rows that fit inside the viewport padding for text of [textPx]. The shell is told this size, so it must
 * match what is drawn. Compose rounds each line up to a whole pixel, so the rows count does too.
 */
internal fun terminalGrid(widthPx: Int, heightPx: Int, paddingPx: Float, textPx: Float): Pair<Int, Int> {
    val cols = ((widthPx - 2 * paddingPx) / (textPx * MONO_ADVANCE)).toInt()
    val rows = ((heightPx - 2 * paddingPx) / ceil(textPx * TERMINAL_LINE_HEIGHT)).toInt()
    return cols.coerceAtLeast(MIN_TERMINAL_COLS) to rows.coerceAtLeast(MIN_TERMINAL_ROWS)
}

private fun notifyTerminalGridResize(
    widthPx: Int,
    heightPx: Int,
    density: androidx.compose.ui.unit.Density,
    textSp: Int,
    onResize: (Int, Int) -> Unit,
) {
    with(density) {
        val (cols, rows) = terminalGrid(widthPx, heightPx, ViewportPadding.toPx(), textSp.sp.toPx())
        onResize(cols, rows)
    }
}

@Suppress("FunctionNaming", "LongParameterList")
@Composable
internal fun TerminalViewport(
    uiStateFlow: StateFlow<TerminalUiState>,
    viewportFocusRequester: FocusRequester,
    onSendText: (String) -> Unit,
    onSendRaw: (String) -> Unit,
    onHardwareKey: (KeyEvent, String) -> Unit,
    onPaste: (String) -> Unit,
    onResize: (Int, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    TrackRecomposition("TerminalViewport")
    val viewportState by uiStateFlow.collectSliceWithLifecycle { it.toViewportState() }
    val hasActiveTab = viewportState.hasActiveTab
    val currentOnSendText by rememberUpdatedState(onSendText)
    val currentOnSendRaw by rememberUpdatedState(onSendRaw)
    val imeController = remember {
        TerminalImeInputController(onSendText = { currentOnSendText(it) }, onSendRaw = { currentOnSendRaw(it) })
    }
    val textInputState = rememberTerminalTextInputState()
    val selectionState = rememberSelectionState()
    val density = LocalDensity.current
    val scrollState = rememberScrollState()
    val activeSnapshot = viewportState.activeSnapshot
    val activeRenderedSnapshot = viewportState.activeRenderedSnapshot

    LaunchedEffect(activeSnapshot) {
        if (activeSnapshot?.isAlternateScreen != true) {
            scrollState.scrollTo(scrollState.maxValue)
        } else {
            scrollState.scrollTo(0)
        }
    }

    val textSp = terminalTextSp(LocalHelixFormFactor.current)
    Card(
        modifier = modifier
            // Isolate terminal output & scroll repaints into their own render layer (RepaintBoundary equivalent).
            .graphicsLayer()
            .focusRequester(viewportFocusRequester)
            .terminalTextInput(controller = imeController, state = textInputState, enabled = hasActiveTab)
            .focusable()
            .onPreviewKeyEvent { keyEvent ->
                val encoded = mapHardwareKeyEventToVt100(keyEvent)
                if (encoded != null) onHardwareKey(keyEvent, encoded)
                encoded != null
            }
            .onSizeChanged { size -> notifyTerminalGridResize(size.width, size.height, density, textSp, onResize) },
        colors = CardDefaults.cardColors(containerColor = VIEWPORT_BG),
        shape = RoundedCornerShape(CornerMedium),
    ) {
        TerminalViewportBody(
            hasActiveTab = hasActiveTab,
            activeSnapshot = activeSnapshot,
            preRenderedAnnotated = activeRenderedSnapshot,
            scrollState = scrollState,
            selectionState = selectionState,
            onTap = {
                if (hasActiveTab) {
                    if (selectionState.selectedTexts.isNotEmpty()) {
                        selectionState.clear()
                    } else {
                        textInputState.requestKeyboard()
                        viewportFocusRequester.requestFocus()
                    }
                }
            },
            onPaste = onPaste,
        )
    }
}

@Suppress("FunctionNaming", "LongParameterList")
@Composable
private fun TerminalViewportBody(
    hasActiveTab: Boolean,
    activeSnapshot: TerminalScreenSnapshot?,
    preRenderedAnnotated: AnnotatedString?,
    scrollState: ScrollState,
    selectionState: SelectionState,
    onTap: () -> Unit,
    onPaste: (String) -> Unit,
) {
    val density = LocalDensity.current
    var viewportContentHeightPx by remember { mutableIntStateOf(0) }
    val textSize = terminalTextSp(LocalHelixFormFactor.current)
    val terminalTextStyle = MaterialTheme.typography.bodySmall.copy(
        fontFamily = FontFamily.Monospace,
        fontSize = textSize.sp,
        lineHeight = (textSize * TERMINAL_LINE_HEIGHT).sp,
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(ViewportPadding)
            .onSizeChanged { viewportContentHeightPx = it.height }
            .pointerInput(hasActiveTab) {
                if (!hasActiveTab) return@pointerInput
                detectTapGestures(onTap = { onTap() })
            }
            .verticalScroll(scrollState),
    ) {
        val fullHeightDp = with(density) { viewportContentHeightPx.coerceAtLeast(1).toDp() }
        if (!hasActiveTab) {
            Box(modifier = Modifier.fillMaxWidth().height(fullHeightDp), contentAlignment = Alignment.Center) {
                Text(
                    text = "No terminal tabs open. Tap + to open an SSH session.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        } else {
            val annotated = preRenderedAnnotated ?: remember(activeSnapshot) {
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
                onPaste = onPaste,
            )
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
    onPaste: (String) -> Unit,
) {
    val density = LocalDensity.current
    val pasteLabel = stringResource(android.R.string.paste)
    var textHeightPx by remember { mutableIntStateOf(0) }

    if (rendered == null) {
        TerminalEmptySpaceArea(
            heightDp = fullHeightDp,
            pasteLabel = pasteLabel,
            canSelectAll = false,
            onPaste = onPaste,
            onSelectAll = {},
        ) {
            Text("[Session connected. Waiting for shell prompt...]", color = VIEWPORT_FG, style = textStyle)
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
        )

        val remainingHeightDp = with(density) { (viewportHeightPx - textHeightPx).coerceAtLeast(0).toDp() }
        if (remainingHeightDp > 0.dp) {
            TerminalEmptySpaceArea(
                heightDp = remainingHeightDp,
                pasteLabel = pasteLabel,
                canSelectAll = rendered.isNotEmpty(),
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
    onPaste: (String) -> Unit,
    onSelectAll: () -> Unit,
    content: @Composable () -> Unit = {},
) {
    val context = LocalContext.current
    var showMenu by remember { mutableStateOf(false) }
    var menuOffset by remember { mutableStateOf(Offset.Zero) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(heightDp)
            .pointerInput(canSelectAll) {
                detectTapGestures(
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
            DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                if (hasClipboardContent(context)) {
                    DropdownMenuItem(
                        text = { Text(pasteLabel) },
                        onClick = {
                            showMenu = false
                            readClipboardText(context)?.takeIf { it.isNotEmpty() }?.let(onPaste)
                        },
                    )
                }
                if (canSelectAll) {
                    DropdownMenuItem(
                        text = { Text("Select all") },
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
