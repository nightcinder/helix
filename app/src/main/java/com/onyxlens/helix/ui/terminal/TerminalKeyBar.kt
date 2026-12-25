@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.terminal

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.ui.cockpit.DockTouchTarget
import com.onyxlens.helix.ui.state.PasteOutcome
import com.onyxlens.helix.ui.theme.CornerMedium
import com.onyxlens.helix.ui.theme.helixItem
import com.onyxlens.helix.ui.theme.helixItemColors
import kotlinx.coroutines.delay

private const val ANSWER_MS = 2_000L
private const val DISABLED_ALPHA = 0.38f
private val KeyGap = 8.dp

internal data class TerminalKeyBarState(
    val writing: Boolean,
    /** False without a shell. tmux needs a shell; Write, Copy and Paste still work. */
    val connected: Boolean,
)

internal class TerminalKeyBarActions(
    val onWrite: () -> Unit,
    /** A finger or a mouse button went down on Copy. */
    val onCopyPressed: () -> Unit,
    /** Returns true when text was copied. */
    val onCopy: () -> Boolean,
    /** Reports whether clipboard text went to the shell, stayed in Write, or was empty. */
    val onPaste: ((PasteOutcome) -> Unit) -> Unit,
    val onTmux: () -> Unit,
)

/** One row always shown under the terminal for what a physical keyboard cannot do: Write, Copy, Paste and tmux. */
@Composable
internal fun TerminalKeyBar(state: TerminalKeyBarState, actions: TerminalKeyBarActions) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = PartSpace)
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(KeyGap),
    ) {
        TerminalBarButton("Write", isActive = state.writing, onClick = actions.onWrite)
        CopyKey(actions)
        PasteKey(actions.onPaste)
        TerminalBarButton("tmux", enabled = state.connected, onClick = actions.onTmux)
    }
}

@Composable
private fun CopyKey(actions: TerminalKeyBarActions) {
    val pressed by rememberUpdatedState(actions.onCopyPressed)
    var presses by remember { mutableIntStateOf(0) }
    var answer by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(presses) {
        if (presses == 0) return@LaunchedEffect
        delay(ANSWER_MS)
        answer = null
    }
    Box(
        modifier = Modifier.pointerInput(Unit) {
            awaitEachGesture {
                // Before the button gets it.
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                pressed()
            }
        },
    ) {
        TerminalBarButton(answer ?: "Copy") {
            answer = if (actions.onCopy()) "Copied" else "Nothing to copy"
            presses++
        }
    }
}

@Composable
private fun PasteKey(onPaste: ((PasteOutcome) -> Unit) -> Unit) {
    var presses by remember { mutableIntStateOf(0) }
    var answer by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(presses, answer) {
        if (answer == null) return@LaunchedEffect
        delay(ANSWER_MS)
        answer = null
    }
    TerminalBarButton(answer ?: "Paste") {
        val token = ++presses
        onPaste { outcome ->
            if (token == presses) {
                answer = when (outcome) {
                    PasteOutcome.SENT -> "Pasted"
                    PasteOutcome.KEPT_IN_WRITE -> "Kept in Write"
                    PasteOutcome.NOTHING -> "Nothing to paste"
                }
            }
        }
    }
}

/** [isActive] is null for a button that only triggers an action, so a screen reader does not call it "not selected". */
@Composable
fun TerminalBarButton(
    label: String,
    isActive: Boolean? = null,
    enabled: Boolean = true,
    description: String? = null,
    onClick: () -> Unit,
) {
    val colors = helixItemColors(isActive == true)
    Box(
        modifier = Modifier
            .helixItem(colors, RoundedCornerShape(CornerMedium))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                if (isActive != null) selected = isActive
                if (description != null) contentDescription = description
            }
            .defaultMinSize(minWidth = DockTouchTarget, minHeight = DockTouchTarget)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = if (enabled) colors.content else colors.content.copy(alpha = DISABLED_ALPHA),
            maxLines = 1,
        )
    }
}
