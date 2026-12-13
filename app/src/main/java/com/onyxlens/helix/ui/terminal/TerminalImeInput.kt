package com.onyxlens.helix.ui.terminal

import android.text.InputType
import android.view.KeyEvent as AndroidKeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusEventModifierNode
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.PlatformTextInputModifierNode
import androidx.compose.ui.platform.establishTextInputSession
import com.onyxlens.helix.terminal.Vt100KeyEncoder
import com.onyxlens.helix.terminal.Vt100SpecialKey
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private const val PRINTABLE_ASCII_START = 0x20
private const val PRINTABLE_ASCII_END = 0x7E
private val PRINTABLE_ASCII_RANGE = PRINTABLE_ASCII_START..PRINTABLE_ASCII_END

private val ANDROID_SPECIAL_KEY_MAP: Map<Int, Vt100SpecialKey> = mapOf(
    AndroidKeyEvent.KEYCODE_ESCAPE to Vt100SpecialKey.ESC,
    AndroidKeyEvent.KEYCODE_TAB to Vt100SpecialKey.TAB,
    AndroidKeyEvent.KEYCODE_ENTER to Vt100SpecialKey.ENTER,
    AndroidKeyEvent.KEYCODE_NUMPAD_ENTER to Vt100SpecialKey.ENTER,
    AndroidKeyEvent.KEYCODE_DEL to Vt100SpecialKey.BACKSPACE,
    AndroidKeyEvent.KEYCODE_FORWARD_DEL to Vt100SpecialKey.DELETE,
    AndroidKeyEvent.KEYCODE_INSERT to Vt100SpecialKey.INSERT,
    AndroidKeyEvent.KEYCODE_DPAD_UP to Vt100SpecialKey.UP,
    AndroidKeyEvent.KEYCODE_DPAD_DOWN to Vt100SpecialKey.DOWN,
    AndroidKeyEvent.KEYCODE_DPAD_RIGHT to Vt100SpecialKey.RIGHT,
    AndroidKeyEvent.KEYCODE_DPAD_LEFT to Vt100SpecialKey.LEFT,
    AndroidKeyEvent.KEYCODE_MOVE_HOME to Vt100SpecialKey.HOME,
    AndroidKeyEvent.KEYCODE_MOVE_END to Vt100SpecialKey.END,
    AndroidKeyEvent.KEYCODE_PAGE_UP to Vt100SpecialKey.PAGE_UP,
    AndroidKeyEvent.KEYCODE_PAGE_DOWN to Vt100SpecialKey.PAGE_DOWN,
    AndroidKeyEvent.KEYCODE_F1 to Vt100SpecialKey.F1,
    AndroidKeyEvent.KEYCODE_F2 to Vt100SpecialKey.F2,
    AndroidKeyEvent.KEYCODE_F3 to Vt100SpecialKey.F3,
    AndroidKeyEvent.KEYCODE_F4 to Vt100SpecialKey.F4,
    AndroidKeyEvent.KEYCODE_F5 to Vt100SpecialKey.F5,
    AndroidKeyEvent.KEYCODE_F6 to Vt100SpecialKey.F6,
    AndroidKeyEvent.KEYCODE_F7 to Vt100SpecialKey.F7,
    AndroidKeyEvent.KEYCODE_F8 to Vt100SpecialKey.F8,
    AndroidKeyEvent.KEYCODE_F9 to Vt100SpecialKey.F9,
    AndroidKeyEvent.KEYCODE_F10 to Vt100SpecialKey.F10,
    AndroidKeyEvent.KEYCODE_F11 to Vt100SpecialKey.F11,
    AndroidKeyEvent.KEYCODE_F12 to Vt100SpecialKey.F12,
)

private val MODIFIER_ONLY_KEYCODES: Set<Int> = setOf(
    AndroidKeyEvent.KEYCODE_SHIFT_LEFT,
    AndroidKeyEvent.KEYCODE_SHIFT_RIGHT,
    AndroidKeyEvent.KEYCODE_CTRL_LEFT,
    AndroidKeyEvent.KEYCODE_CTRL_RIGHT,
    AndroidKeyEvent.KEYCODE_ALT_LEFT,
    AndroidKeyEvent.KEYCODE_ALT_RIGHT,
    AndroidKeyEvent.KEYCODE_META_LEFT,
    AndroidKeyEvent.KEYCODE_META_RIGHT,
    AndroidKeyEvent.KEYCODE_CAPS_LOCK,
    AndroidKeyEvent.KEYCODE_SYM,
    AndroidKeyEvent.KEYCODE_FUNCTION,
)

private val SYMBOL_KEYCODE_MAP: Map<Int, Char> = mapOf(
    AndroidKeyEvent.KEYCODE_SPACE to ' ',
    AndroidKeyEvent.KEYCODE_LEFT_BRACKET to '[',
    AndroidKeyEvent.KEYCODE_RIGHT_BRACKET to ']',
    AndroidKeyEvent.KEYCODE_BACKSLASH to '\\',
    AndroidKeyEvent.KEYCODE_SLASH to '/',
    AndroidKeyEvent.KEYCODE_AT to '@',
    AndroidKeyEvent.KEYCODE_MINUS to '-',
    AndroidKeyEvent.KEYCODE_GRAVE to '`',
)

internal fun androidKeyCodeToPrintableChar(keyCode: Int, shiftPressed: Boolean): Char? {
    val ch = when (keyCode) {
        in AndroidKeyEvent.KEYCODE_A..AndroidKeyEvent.KEYCODE_Z ->
            ('a'.code + (keyCode - AndroidKeyEvent.KEYCODE_A)).toChar()
        in AndroidKeyEvent.KEYCODE_0..AndroidKeyEvent.KEYCODE_9 ->
            ('0'.code + (keyCode - AndroidKeyEvent.KEYCODE_0)).toChar()
        else -> SYMBOL_KEYCODE_MAP[keyCode]
    } ?: return null
    return if (shiftPressed && ch.isLetter()) ch.uppercaseChar() else ch
}

private data class ResolvedKeyPayload(val payload: String, val isRaw: Boolean)

private fun resolveKeyAction(
    keyCode: Int,
    unicodeChar: Int,
    ctrlPressed: Boolean,
    altPressed: Boolean,
    shiftPressed: Boolean,
): ResolvedKeyPayload? {
    val special = ANDROID_SPECIAL_KEY_MAP[keyCode]
    val modified = if (special == null && (ctrlPressed || altPressed)) {
        val baseChar = androidKeyCodeToPrintableChar(keyCode, shiftPressed)
            ?: unicodeChar.takeIf { it in PRINTABLE_ASCII_RANGE }?.toChar()
        baseChar?.let {
            ResolvedKeyPayload(
                payload = Vt100KeyEncoder.encodeModifiedInput(
                    input = it.toString(),
                    ctrlActive = ctrlPressed,
                    altActive = altPressed,
                ),
                isRaw = true,
            )
        }
    } else {
        null
    }
    return when {
        special != null -> ResolvedKeyPayload(special.sequence, isRaw = true)
        modified != null -> modified
        unicodeChar >= PRINTABLE_ASCII_START -> ResolvedKeyPayload(unicodeChar.toChar().toString(), isRaw = false)
        else -> null
    }
}

private fun commonPrefixLength(first: String, second: String): Int {
    val limit = minOf(first.length, second.length)
    var idx = 0
    while (idx < limit && first[idx] == second[idx]) {
        idx++
    }
    return idx
}

/**
 * Translates Android IME [InputConnection] callbacks and key events into VT100 terminal byte sequences.
 * Pure Kotlin so key/text/composing/backspace/control flows can be unit-tested without Android views.
 */
internal class TerminalImeInputController(
    private val onSendText: (String) -> Unit,
    private val onSendRaw: (String) -> Unit,
) {
    private var composingText: String = ""

    fun commitText(text: CharSequence?) {
        val next = text?.toString().orEmpty()
        diffAndEmit(previous = composingText, next = next)
        composingText = ""
    }

    fun setComposingText(text: CharSequence?) {
        val next = text?.toString().orEmpty()
        diffAndEmit(previous = composingText, next = next)
        composingText = next
    }

    fun finishComposingText() {
        composingText = ""
    }

    fun deleteSurroundingText(beforeLength: Int, @Suppress("UNUSED_PARAMETER") afterLength: Int) {
        if (beforeLength <= 0) return
        if (composingText.isNotEmpty()) {
            composingText = composingText.dropLast(beforeLength.coerceAtMost(composingText.length))
        }
        onSendRaw(Vt100SpecialKey.BACKSPACE.sequence.repeat(beforeLength))
    }

    fun performEditorAction() {
        composingText = ""
        onSendRaw(Vt100SpecialKey.ENTER.sequence)
    }

    fun resetComposing() {
        composingText = ""
    }

    fun handleAndroidKeyEvent(event: AndroidKeyEvent): Boolean {
        @Suppress("DEPRECATION")
        val multipleChars = if (event.action == AndroidKeyEvent.ACTION_MULTIPLE) event.characters else null
        return handleKeyCode(
            action = event.action,
            keyCode = event.keyCode,
            unicodeChar = event.getUnicodeChar(event.metaState),
            ctrlPressed = event.isCtrlPressed,
            altPressed = event.isAltPressed,
            shiftPressed = event.isShiftPressed,
            multipleCharacters = multipleChars,
        )
    }

    fun handleKeyCode(
        action: Int,
        keyCode: Int,
        unicodeChar: Int,
        ctrlPressed: Boolean,
        altPressed: Boolean,
        shiftPressed: Boolean,
        multipleCharacters: String? = null,
    ): Boolean {
        if (keyCode in MODIFIER_ONLY_KEYCODES) return false
        var handled = false
        if (action == AndroidKeyEvent.ACTION_MULTIPLE) {
            val chars = multipleCharacters?.takeIf { it.isNotEmpty() }
            if (chars != null) {
                emitNormalizedText(chars)
                handled = true
            }
        } else {
            val resolved = resolveKeyAction(
                keyCode = keyCode,
                unicodeChar = unicodeChar,
                ctrlPressed = ctrlPressed,
                altPressed = altPressed,
                shiftPressed = shiftPressed,
            )
            if (resolved != null && (action == AndroidKeyEvent.ACTION_UP || action == AndroidKeyEvent.ACTION_DOWN)) {
                if (action == AndroidKeyEvent.ACTION_DOWN) {
                    dispatchResolvedKey(keyCode, resolved)
                }
                handled = true
            }
        }
        return handled
    }

    private fun dispatchResolvedKey(keyCode: Int, resolved: ResolvedKeyPayload) {
        if (resolved.isRaw) {
            if (keyCode == AndroidKeyEvent.KEYCODE_DEL && composingText.isNotEmpty()) {
                composingText = composingText.dropLast(1)
            }
            onSendRaw(resolved.payload)
        } else {
            onSendText(resolved.payload)
        }
    }

    private fun diffAndEmit(previous: String, next: String) {
        val commonPrefix = commonPrefixLength(previous, next)
        val deleteCount = previous.length - commonPrefix
        if (deleteCount > 0) {
            onSendRaw(Vt100SpecialKey.BACKSPACE.sequence.repeat(deleteCount))
        }
        val added = next.substring(commonPrefix)
        if (added.isNotEmpty()) {
            emitNormalizedText(added)
        }
    }

    private fun emitNormalizedText(text: String) {
        val normalized = text.replace("\r\n", "\r").replace('\n', '\r')
        if (normalized.isEmpty()) return
        if (normalized == Vt100SpecialKey.ENTER.sequence) {
            onSendRaw(Vt100SpecialKey.ENTER.sequence)
        } else {
            onSendText(normalized)
        }
    }
}

private class TerminalInputConnection(
    targetView: View,
    private val controller: TerminalImeInputController,
) : BaseInputConnection(targetView, false) {

    override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
        controller.commitText(text)
        return true
    }

    override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
        controller.setComposingText(text)
        return true
    }

    override fun finishComposingText(): Boolean {
        controller.finishComposingText()
        return true
    }

    override fun setComposingRegion(start: Int, end: Int): Boolean = true

    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
        controller.deleteSurroundingText(beforeLength, afterLength)
        return true
    }

    override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean {
        controller.deleteSurroundingText(beforeLength, afterLength)
        return true
    }

    override fun performEditorAction(editorAction: Int): Boolean {
        controller.performEditorAction()
        return true
    }

    override fun sendKeyEvent(event: AndroidKeyEvent): Boolean {
        return controller.handleAndroidKeyEvent(event) || super.sendKeyEvent(event)
    }

    override fun closeConnection() {
        controller.resetComposing()
        super.closeConnection()
    }
}

private fun configureTerminalEditorInfo(outAttrs: EditorInfo) {
    outAttrs.inputType = InputType.TYPE_CLASS_TEXT or
        InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
        InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or
        EditorInfo.IME_FLAG_NO_EXTRACT_UI or
        EditorInfo.IME_ACTION_NONE
}

internal class TerminalTextInputState {
    internal var node: TerminalTextInputNode? = null

    fun requestKeyboard() {
        node?.requestKeyboard()
    }
}

@Composable
internal fun rememberTerminalTextInputState(): TerminalTextInputState = remember {
    TerminalTextInputState()
}

internal fun Modifier.terminalTextInput(
    controller: TerminalImeInputController,
    state: TerminalTextInputState,
    enabled: Boolean,
): Modifier = this.then(
    TerminalTextInputElement(
        controller = controller,
        state = state,
        enabled = enabled,
    ),
)

private data class TerminalTextInputElement(
    val controller: TerminalImeInputController,
    val state: TerminalTextInputState,
    val enabled: Boolean,
) : ModifierNodeElement<TerminalTextInputNode>() {

    override fun create(): TerminalTextInputNode = TerminalTextInputNode(
        controller = controller,
        state = state,
        enabled = enabled,
    )

    override fun update(node: TerminalTextInputNode) {
        node.update(controller = controller, state = state, enabled = enabled)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "terminalTextInput"
        properties["enabled"] = enabled
    }
}

internal class TerminalTextInputNode(
    private var controller: TerminalImeInputController,
    private var state: TerminalTextInputState,
    private var enabled: Boolean,
) : Modifier.Node(),
    PlatformTextInputModifierNode,
    FocusEventModifierNode,
    CompositionLocalConsumerModifierNode {

    private var isFocused: Boolean = false
    private var pendingShowKeyboard: Boolean = false
    private var inputSessionJob: Job? = null

    override fun onAttach() {
        state.node = this
    }

    fun update(controller: TerminalImeInputController, state: TerminalTextInputState, enabled: Boolean) {
        if (this.state !== state) {
            if (this.state.node === this) {
                this.state.node = null
            }
            this.state = state
            state.node = this
        }
        this.controller = controller
        val wasEnabled = this.enabled
        this.enabled = enabled
        if (!enabled) {
            pendingShowKeyboard = false
            stopSession()
        } else if (!wasEnabled && isFocused) {
            startSession()
        }
    }

    fun requestKeyboard() {
        if (!enabled) return
        if (isFocused && inputSessionJob?.isActive == true) {
            currentValueOf(LocalSoftwareKeyboardController)?.show()
        } else {
            pendingShowKeyboard = true
            if (isFocused) {
                startSession()
            }
        }
    }

    override fun onFocusEvent(focusState: FocusState) {
        val nowFocused = focusState.isFocused
        if (nowFocused == isFocused) return
        isFocused = nowFocused
        if (nowFocused && enabled) {
            startSession()
        } else {
            pendingShowKeyboard = false
            stopSession()
        }
    }

    override fun onDetach() {
        if (state.node === this) {
            state.node = null
        }
        pendingShowKeyboard = false
        stopSession()
    }

    private fun startSession() {
        inputSessionJob?.cancel()
        inputSessionJob = coroutineScope.launch {
            establishTextInputSession {
                if (pendingShowKeyboard) {
                    pendingShowKeyboard = false
                    launch {
                        currentValueOf(LocalSoftwareKeyboardController)?.show()
                    }
                }
                startInputMethod { outAttrs ->
                    configureTerminalEditorInfo(outAttrs)
                    TerminalInputConnection(view, controller)
                }
            }
        }
    }

    private fun stopSession() {
        inputSessionJob?.cancel()
        inputSessionJob = null
        controller.resetComposing()
    }
}
