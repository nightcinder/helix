package com.onyxlens.helix.ui.stream

import android.view.View
import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
internal fun rememberStreamFocus(): StreamFocus {
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    return remember(view, scope, focusManager) { StreamFocus(view, scope, focusManager) }
}

/**
 * Decides when the stream may have the keyboard focus. The terminal can be in the same window, and a stream can fail,
 * connect or come back while somebody types there: the focus then stays where it is, or the next keys would start a
 * stream or go to the PC. A press on Start brings it here at once, because then somebody asked for the stream.
 *
 * Keys that somebody types for the PC while its picture breaks off do nothing on the launch screen, until that person
 * has clicked, tapped, or moved the focus with Tab or an arrow.
 */
@Stable
internal class StreamFocus(
    private val view: View,
    private val scope: CoroutineScope,
    private val focusManager: FocusManager,
) {
    /** For the part of the launch screen that listens to Enter. */
    val launchScreen = FocusRequester()

    private val anythingInTheArea = FocusRequester()
    private var inside = false
    private var movedAway = false
    private var disappeared = false

    /** Before the window was drawn for the first time nobody can have put the focus anywhere. */
    private var newWindow = !view.isLaidOut

    private var hadPicture = false

    /** The last picture ended by itself, and since then nobody ended or started a stream. */
    private var brokeOff = false
    private var keysWait = false

    /** Goes around everything that is part of the stream: its controls and what [content] goes around. */
    val area: Modifier = Modifier
        .onFocusChanged { onFocus(it.hasFocus) }
        // Only runs when something else takes the focus, not when what had it disappears.
        .focusProperties {
            onExit = {
                movedAway = true
                keysWait = false
            }
        }
        .focusGroup()

    /** Goes around the picture, the launch screen and the settings. */
    val content: Modifier = Modifier
        .focusRequester(anythingInTheArea)
        .onPreviewKeyEvent(::holdBack)
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) keysWait = false
                }
            }
        }

    /** To be told every state of the stream. */
    fun streamIs(state: StreamConnectionState) {
        val picture = isInAppStreaming(state)
        val endedNow = hadPicture && !picture
        hadPicture = picture
        brokeOff = (brokeOff || endedNow) && endedByItself(state)
        keysWait = brokeOff && (keysWait || (endedNow && mayTakeFocus()))
    }

    /** True for a key that was meant for the PC. */
    private fun holdBack(event: KeyEvent): Boolean {
        if (!keysWait || event.nativeKeyEvent.isSystem) return false
        val pressed = event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0
        val arrow = ARROWS[event.key]
        if (pressed && event.key == Key.Tab) keysWait = false
        // An arrow may have nowhere to go from here. Then it leads to the first button.
        if (pressed && arrow != null) {
            keysWait = !(focusManager.moveFocus(arrow) || focusManager.moveFocus(FocusDirection.Next))
        }
        return keysWait || arrow != null
    }

    /**
     * For whatever wants the focus without a press: true when it is in the area already, when it just got lost there,
     * or when nothing in the window has it. The first one to ask in a new window gets a yes: what has the focus then
     * got it from Android.
     */
    fun mayTakeFocus(): Boolean {
        val holder = view.rootView.findFocus()
        val untouched = newWindow
        newWindow = false
        return untouched || inside || holder == null || (disappeared && holder === view)
    }

    fun offerToLaunchScreen() {
        if (!mayTakeFocus()) return
        // Nobody moved the focus here, so the next key is still not for the launch screen.
        if (brokeOff && !inside && !disappeared) keysWait = true
        launchScreen.requestFocus()
    }

    /** Somebody pressed Start, or another button that leads to a picture. */
    fun takeForStream() {
        if (!inside) launchScreen.requestFocus()
    }

    private fun onFocus(hasFocus: Boolean) {
        val lost = inside && !hasFocus && !movedAway
        inside = hasFocus
        movedAway = false
        // Not at once: this can be in the middle of taking the old content away.
        if (lost) {
            disappeared = true
            scope.launch { takeBack() }
        }
    }

    /**
     * What had the focus is gone: the picture, a button or a page. With a keyboard in use Android then gives the focus
     * to the first control of the window, which nobody asked for. The new picture, or another view that has it by now,
     * keeps it.
     */
    private fun takeBack() {
        val free = mayTakeFocus()
        disappeared = false
        if (free && !inside && !launchScreen.requestFocus()) anythingInTheArea.requestFocus()
    }
}

private val ARROWS = mapOf(
    Key.DirectionUp to FocusDirection.Up,
    Key.DirectionDown to FocusDirection.Down,
    Key.DirectionLeft to FocusDirection.Left,
    Key.DirectionRight to FocusDirection.Right,
)

/** Whether a stream that has no picture any more ended without the user. The PC can end one too, and says so. */
private fun endedByItself(state: StreamConnectionState): Boolean = when (state.status) {
    StreamConnectionStatus.Reconnecting, StreamConnectionStatus.Error -> true
    StreamConnectionStatus.Disconnected -> state.errorMessage != null
    else -> false
}
