package com.onyxlens.helix.ui.terminal

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.ui.state.TerminalKeysWish
import com.onyxlens.helix.ui.theme.CornerLarge
import com.onyxlens.helix.ui.theme.HelixButton

internal const val WRITE_MAX_LINES = 4

/** Enter while nothing can be sent: the next line begins, so that two commands do not become one. */
internal fun TextFieldValue.withBreak(): TextFieldValue =
    TextFieldValue(text.replaceRange(selection.min, selection.max, "\n"), TextRange(selection.min + 1))

/**
 * A whole line at once. [canSend] is false without a shell: the text then waits here. [maxLines] caps the visible
 * height when the window is low, while keeping multiline text editable and scrollable.
 */
@Suppress("FunctionNaming", "LongParameterList") // Compose UI conventions.
@Composable
internal fun TerminalWriteField(
    text: String,
    canSend: Boolean,
    onChange: (String) -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
    keysWish: TerminalKeysWish? = null,
    tabId: String? = null,
    maxLines: Int = WRITE_MAX_LINES,
) {
    val focus = remember { FocusRequester() }
    var field by remember { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    // Text that did not come from this field, such as a key on its way here, has the cursor behind it.
    val shown = if (field.text == text) field else TextFieldValue(text, TextRange(text.length))
    TakeTheKeys(keysWish, tabId) { focus.requestFocus() }
    // A paste brings more than one line, and so does Enter without a shell. A single line keeps Send on the keyboard.
    val oneLine = '\n' !in text
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OutlinedTextField(
            value = shown,
            onValueChange = {
                field = it
                if (it.text != text) onChange(it.text)
            },
            placeholder = { Text("Write it here, then send", style = MaterialTheme.typography.bodyMedium) },
            modifier = Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = "Command" },
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            singleLine = oneLine,
            maxLines = if (oneLine) 1 else maxLines.coerceAtLeast(1),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(
                onSend = {
                    if (canSend) {
                        onSend()
                    } else if (text.isNotBlank()) {
                        field = shown.withBreak()
                        onChange(field.text)
                    }
                },
            ),
            shape = RoundedCornerShape(CornerLarge),
        )
        HelixButton("Send", onClick = onSend, enabled = canSend && text.isNotBlank())
    }
}
