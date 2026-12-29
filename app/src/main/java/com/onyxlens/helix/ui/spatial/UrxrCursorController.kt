package com.onyxlens.helix.ui.spatial

import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Window
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.core.model.StreamInputEvent
import com.onyxlens.helix.stream.KeyboardTranslator
import com.onyxlens.helix.ui.state.SpecialTerminalKey
import com.onyxlens.helix.ui.state.TrackRecomposition
import com.onyxlens.helix.ui.state.collectSlice
import com.onyxlens.helix.ui.theme.HelixAction
import com.onyxlens.helix.ui.theme.HelixPanel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.roundToInt

/** Pixel rectangle in the Presentation window's coordinate space (`[left, right) x [top, bottom)`). */
@Immutable
data class UrxrRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val isEmpty: Boolean get() = width <= 0f || height <= 0f
    val centerX: Float get() = left + width / 2f
    val centerY: Float get() = top + height / 2f

    fun contains(x: Float, y: Float): Boolean =
        !isEmpty && x >= left && x < right && y >= top && y < bottom
}

/**
 * Fits an aspect-ratio box inside [container], matching `StreamScreen`'s centered video well so panel-local
 * cursor coordinates map onto the active remote desktop surface rather than letterbox bars.
 */
fun fitAspectRect(container: UrxrRect, aspectRatio: Float): UrxrRect {
    if (container.isEmpty || aspectRatio <= 0f) return container
    val availableAspect = container.width / container.height
    val (fittedW, fittedH) = if (availableAspect > aspectRatio) {
        (container.height * aspectRatio) to container.height
    } else {
        container.width to (container.width / aspectRatio)
    }
    val dx = (container.width - fittedW) / 2f
    val dy = (container.height - fittedH) / 2f
    return UrxrRect(
        left = container.left + dx,
        top = container.top + dy,
        right = container.left + dx + fittedW,
        bottom = container.top + dy + fittedH,
    )
}

/** Position-driven input destination. There is no user-facing mode switch. */
enum class UrxrPointerTarget {
    HELIX_UI,
    MOONLIGHT,
}

/** Destination captured when the on-glasses keyboard opens, following the panel under the cursor. */
enum class UrxrKeyboardTarget {
    HELIX_UI,
    TERMINAL,
    MOONLIGHT,
}

enum class UrxrSyntheticMotionKind {
    HOVER_ENTER,
    HOVER_MOVE,
    HOVER_EXIT,
    DOWN,
    MOVE,
    UP,
    RIGHT_CLICK,
    SCROLL,
}

@Immutable
data class UrxrSyntheticMotion(
    val kind: UrxrSyntheticMotionKind,
    val x: Float,
    val y: Float,
    val vScroll: Float = 0f,
    val hScroll: Float = 0f,
)

/** Abstraction over Presentation window `MotionEvent` injection so routing is deterministically unit-tested on JVM. */
fun interface PresentationMotionSink {
    fun dispatch(motion: UrxrSyntheticMotion)
}

/** Abstraction over Presentation window `KeyEvent` injection for Helix UI search fields and Back navigation. */
fun interface PresentationKeySink {
    fun dispatchKeyCode(keyCode: Int, shift: Boolean): Boolean
    fun dispatchChar(ch: Char): Boolean = dispatchKeyCode(androidKeyCodeForAscii(ch), ch.isUpperCase())
}

@Immutable
data class UrxrCursorState(
    val xPx: Float = DEFAULT_WIDTH_PX / 2f,
    val yPx: Float = DEFAULT_HEIGHT_PX / 2f,
    val viewportWidthPx: Float = DEFAULT_WIDTH_PX,
    val viewportHeightPx: Float = DEFAULT_HEIGHT_PX,
    val pointerTarget: UrxrPointerTarget = UrxrPointerTarget.HELIX_UI,
    val cheatSheetVisible: Boolean = false,
    val keyboardVisible: Boolean = false,
    val keyboardTarget: UrxrKeyboardTarget = UrxrKeyboardTarget.HELIX_UI,
    val dockFocusCount: Int = 0,
) {
    /**
     * Local cursor hides while over an active Moonlight panel so only the remote desktop cursor is visible;
     * leaving the panel edge or opening an on-glasses overlay restores the Helix cursor immediately.
     */
    val isLocalCursorVisible: Boolean
        get() = pointerTarget == UrxrPointerTarget.HELIX_UI

    companion object {
        const val DEFAULT_WIDTH_PX = 1920f
        const val DEFAULT_HEIGHT_PX = 1200f
    }
}

/**
 * Single Presentation-space cursor controller for URXR glasses.
 *
 * Input goes where the cursor is, with zero mode switches:
 * - Over an active Moonlight stream panel (while no on-glasses overlay is open), moves send absolute
 *   [StreamInputEvent.MousePosition] events mapped to the remote desktop resolution, clicks send remote mouse
 *   buttons, two-finger drags send high-resolution scroll, and the local cursor overlay hides.
 * - Outside the Moonlight panel, moves inject `ACTION_HOVER_MOVE` (`SOURCE_MOUSE`), taps inject `ACTION_DOWN` +
 *   `ACTION_UP`, and two-finger drags inject `ACTION_SCROLL` (`AXIS_VSCROLL` / `AXIS_HSCROLL`) into the
 *   Presentation window.
 * - Crossing into or out of the active Moonlight panel fires [onBoundaryCrossHaptic] once per boundary transition.
 */
@Stable
class UrxrCursorController(
    initialViewportWidthPx: Float = UrxrCursorState.DEFAULT_WIDTH_PX,
    initialViewportHeightPx: Float = UrxrCursorState.DEFAULT_HEIGHT_PX,
    private val onStreamInput: (StreamInputEvent) -> Unit = {},
    private val onTerminalInput: (String) -> Unit = {},
    private val onTerminalSpecialKey: (SpecialTerminalKey) -> Unit = {},
    private val onBoundaryCrossHaptic: () -> Unit = {},
    private val onNavigateBack: (() -> Boolean)? = null,
) {
    private val safeInitW = initialViewportWidthPx.coerceAtLeast(1f)
    private val safeInitH = initialViewportHeightPx.coerceAtLeast(1f)

    private val _state = MutableStateFlow(
        UrxrCursorState(
            xPx = safeInitW / 2f,
            yPx = safeInitH / 2f,
            viewportWidthPx = safeInitW,
            viewportHeightPx = safeInitH,
        ),
    )
    val state: StateFlow<UrxrCursorState> = _state.asStateFlow()

    private var motionSink: PresentationMotionSink? = null
    private var keySink: PresentationKeySink? = null
    private var dynamicBackHandler: (() -> Boolean)? = null

    private var moonlightBounds: UrxrRect? = null
    private var moonlightStreamActive: Boolean = false
    private var remoteDesktopWidth: Int = 1920
    private var remoteDesktopHeight: Int = 1200

    private var terminalBounds: UrxrRect? = null
    private var dockBounds: UrxrRect? = null

    private var viewportInitialized = false
    private var cursorMovedByUser = false
    private var helixHoverEntered = false
    private var scrollResidualX = 0f
    private var scrollResidualY = 0f

    fun attachMotionSink(sink: PresentationMotionSink?) {
        motionSink = sink
        helixHoverEntered = false
        val current = _state.value
        if (current.pointerTarget == UrxrPointerTarget.HELIX_UI && sink != null) {
            dispatchHelixHover(current.xPx, current.yPx)
        }
    }

    fun attachKeySink(sink: PresentationKeySink?) {
        keySink = sink
    }

    fun setBackHandler(handler: (() -> Boolean)?) {
        dynamicBackHandler = handler
    }

    fun setViewportSize(widthPx: Float, heightPx: Float) {
        if (widthPx <= 0f || heightPx <= 0f) return
        val current = _state.value
        val nextX: Float
        val nextY: Float
        if (!viewportInitialized && !cursorMovedByUser) {
            nextX = (widthPx / 2f).coerceIn(0f, maxCoord(widthPx))
            nextY = (heightPx / 2f).coerceIn(0f, maxCoord(heightPx))
        } else {
            nextX = current.xPx.coerceIn(0f, maxCoord(widthPx))
            nextY = current.yPx.coerceIn(0f, maxCoord(heightPx))
        }
        viewportInitialized = true
        val nextTarget = targetAt(nextX, nextY, current.keyboardVisible, current.cheatSheetVisible)
        _state.value = current.copy(
            xPx = nextX,
            yPx = nextY,
            viewportWidthPx = widthPx,
            viewportHeightPx = heightPx,
            pointerTarget = nextTarget,
        )
    }

    fun setMoonlightPanel(
        bounds: UrxrRect?,
        streamActive: Boolean,
        remoteWidth: Int = 1920,
        remoteHeight: Int = 1200,
    ) {
        moonlightBounds = bounds?.takeIf { !it.isEmpty }
        moonlightStreamActive = streamActive && moonlightBounds != null
        remoteDesktopWidth = remoteWidth.coerceIn(1, Short.MAX_VALUE.toInt())
        remoteDesktopHeight = remoteHeight.coerceIn(1, Short.MAX_VALUE.toInt())
        reconcileTarget(emitBoundaryHaptic = false)
    }

    fun setTerminalPanel(bounds: UrxrRect?) {
        terminalBounds = bounds?.takeIf { !it.isEmpty }
    }

    fun setDockBounds(bounds: UrxrRect?) {
        dockBounds = bounds?.takeIf { !it.isEmpty }
    }

    /** Relative cursor movement in Presentation pixels. */
    fun moveBy(dxPx: Float, dyPx: Float) {
        if (dxPx == 0f && dyPx == 0f) return
        val current = _state.value
        if (current.cheatSheetVisible) {
            setCheatSheetVisible(false)
        }
        moveTo(current.xPx + dxPx, current.yPx + dyPx)
    }

    /** Absolute cursor placement in Presentation pixels, clamped to the viewport. */
    fun moveTo(xPx: Float, yPx: Float) {
        cursorMovedByUser = true
        val current = _state.value
        val clampedX = xPx.coerceIn(0f, maxCoord(current.viewportWidthPx))
        val clampedY = yPx.coerceIn(0f, maxCoord(current.viewportHeightPx))
        val previousTarget = current.pointerTarget
        val nextTarget = targetAt(clampedX, clampedY, current.keyboardVisible, current.cheatSheetVisible)

        _state.value = current.copy(
            xPx = clampedX,
            yPx = clampedY,
            pointerTarget = nextTarget,
        )

        if (previousTarget != nextTarget) {
            handleTargetTransition(previousTarget, nextTarget, clampedX, clampedY, emitBoundaryHaptic = true)
        } else {
            when (nextTarget) {
                UrxrPointerTarget.MOONLIGHT -> sendMoonlightPosition(clampedX, clampedY)
                UrxrPointerTarget.HELIX_UI -> dispatchHelixHover(clampedX, clampedY)
            }
        }
    }

    /** Primary tap / select at the current cursor position. */
    fun click() {
        val current = _state.value
        if (current.cheatSheetVisible) {
            setCheatSheetVisible(false)
            return
        }
        when (current.pointerTarget) {
            UrxrPointerTarget.MOONLIGHT -> {
                sendMoonlightPosition(current.xPx, current.yPx)
                onStreamInput(StreamInputEvent.MouseButton(StreamInputEvent.MouseButton.BUTTON_LEFT, true))
                onStreamInput(StreamInputEvent.MouseButton(StreamInputEvent.MouseButton.BUTTON_LEFT, false))
            }
            UrxrPointerTarget.HELIX_UI -> {
                motionSink?.dispatch(UrxrSyntheticMotion(UrxrSyntheticMotionKind.DOWN, current.xPx, current.yPx))
                motionSink?.dispatch(UrxrSyntheticMotion(UrxrSyntheticMotionKind.UP, current.xPx, current.yPx))
                dispatchHelixHover(current.xPx, current.yPx)
            }
        }
    }

    /** Two-finger tap right-click at the current cursor position. */
    fun rightClick() {
        val current = _state.value
        if (current.cheatSheetVisible) {
            setCheatSheetVisible(false)
            return
        }
        when (current.pointerTarget) {
            UrxrPointerTarget.MOONLIGHT -> {
                sendMoonlightPosition(current.xPx, current.yPx)
                onStreamInput(StreamInputEvent.MouseButton(StreamInputEvent.MouseButton.BUTTON_RIGHT, true))
                onStreamInput(StreamInputEvent.MouseButton(StreamInputEvent.MouseButton.BUTTON_RIGHT, false))
            }
            UrxrPointerTarget.HELIX_UI -> {
                motionSink?.dispatch(UrxrSyntheticMotion(UrxrSyntheticMotionKind.RIGHT_CLICK, current.xPx, current.yPx))
            }
        }
    }

    /**
     * Two-finger scroll at the current cursor position.
     * [dxPx] / [dyPx] are finger drag deltas on the trackpad (positive [dyPx] = fingers moving down).
     */
    fun scroll(dxPx: Float, dyPx: Float) {
        if (abs(dxPx) < SCROLL_EPSILON && abs(dyPx) < SCROLL_EPSILON) return
        val current = _state.value
        if (current.cheatSheetVisible) {
            setCheatSheetVisible(false)
        }
        when (current.pointerTarget) {
            UrxrPointerTarget.MOONLIGHT -> {
                scrollResidualY += dyPx * MOONLIGHT_SCROLL_UNITS_PER_PX
                val unitsY = scrollResidualY.toInt()
                if (unitsY != 0) {
                    scrollResidualY -= unitsY
                    val clampedY = unitsY.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                    onStreamInput(StreamInputEvent.HighResScroll(clampedY))
                }
                scrollResidualX += -dxPx * MOONLIGHT_SCROLL_UNITS_PER_PX
                val unitsX = scrollResidualX.toInt()
                if (unitsX != 0) {
                    scrollResidualX -= unitsX
                    val clampedX = unitsX.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                    onStreamInput(StreamInputEvent.HighResHScroll(clampedX))
                }
            }
            UrxrPointerTarget.HELIX_UI -> {
                val vScroll = (dyPx / HELIX_PX_PER_SCROLL_NOTCH).coerceIn(-MAX_SCROLL_NOTCHES, MAX_SCROLL_NOTCHES)
                val hScroll = (-dxPx / HELIX_PX_PER_SCROLL_NOTCH).coerceIn(-MAX_SCROLL_NOTCHES, MAX_SCROLL_NOTCHES)
                if (vScroll != 0f || hScroll != 0f) {
                    motionSink?.dispatch(
                        UrxrSyntheticMotion(
                            kind = UrxrSyntheticMotionKind.SCROLL,
                            x = current.xPx,
                            y = current.yPx,
                            vScroll = vScroll,
                            hScroll = hScroll,
                        ),
                    )
                }
            }
        }
    }

    /** Volume-Down hold recenter: places the cursor back at the centre of the Presentation. */
    fun recenter() {
        val current = _state.value
        moveTo(current.viewportWidthPx / 2f, current.viewportHeightPx / 2f)
    }

    /** Right-edge thumb action: warps the cursor straight onto the glasses dock so toggles are one tap away. */
    fun focusDock() {
        val current = _state.value
        if (current.cheatSheetVisible || current.keyboardVisible) {
            _state.value = current.copy(cheatSheetVisible = false, keyboardVisible = false)
        }
        val dock = dockBounds
        val targetX = dock?.centerX ?: (current.viewportWidthPx / 2f)
        val targetY = dock?.centerY ?: DEFAULT_DOCK_CENTER_Y_PX
        _state.value = _state.value.copy(dockFocusCount = _state.value.dockFocusCount + 1)
        moveTo(targetX, targetY)
    }

    /** Left-edge thumb action: dismisses overlays first, then triggers Back on the glasses. */
    fun performBack() {
        val current = _state.value
        if (current.cheatSheetVisible) {
            setCheatSheetVisible(false)
            return
        }
        if (current.keyboardVisible) {
            setKeyboardVisible(false)
            return
        }
        val handled = (dynamicBackHandler?.invoke() == true) || (onNavigateBack?.invoke() == true)
        if (!handled) {
            keySink?.dispatchKeyCode(KEYCODE_BACK, shift = false)
        }
    }

    /** Shows or hides the 1-second finger-rest gesture cheat-sheet card on the glasses. */
    fun setCheatSheetVisible(visible: Boolean) {
        val current = _state.value
        if (current.cheatSheetVisible == visible) return
        _state.value = current.copy(cheatSheetVisible = visible)
        reconcileTarget(emitBoundaryHaptic = false)
    }

    /** Bottom-edge thumb action: toggles the on-glasses keyboard, capturing the panel currently under the cursor. */
    fun toggleKeyboard() {
        setKeyboardVisible(!_state.value.keyboardVisible)
    }

    fun setKeyboardVisible(visible: Boolean) {
        val current = _state.value
        if (current.keyboardVisible == visible) return
        val capturedTarget = if (visible) {
            when {
                moonlightStreamActive && moonlightBounds?.contains(current.xPx, current.yPx) == true ->
                    UrxrKeyboardTarget.MOONLIGHT
                terminalBounds?.contains(current.xPx, current.yPx) == true ->
                    UrxrKeyboardTarget.TERMINAL
                else -> UrxrKeyboardTarget.HELIX_UI
            }
        } else {
            current.keyboardTarget
        }
        _state.value = current.copy(
            keyboardVisible = visible,
            cheatSheetVisible = if (visible) false else current.cheatSheetVisible,
            keyboardTarget = capturedTarget,
        )
        reconcileTarget(emitBoundaryHaptic = false)
    }

    /** Sends a character from the on-glasses keyboard to the active panel target. */
    fun sendKeyboardChar(ch: Char) {
        when (_state.value.keyboardTarget) {
            UrxrKeyboardTarget.MOONLIGHT -> {
                val (vk, shift) = KeyboardTranslator.vkForChar(ch) ?: return
                val mods: Byte = if (shift) KeyboardTranslator.MODIFIER_SHIFT else 0
                val code = ((0x80 shl 8) or vk).toShort()
                onStreamInput(StreamInputEvent.Key(code, StreamInputEvent.Key.ACTION_DOWN, mods))
                onStreamInput(StreamInputEvent.Key(code, StreamInputEvent.Key.ACTION_UP, mods))
            }
            UrxrKeyboardTarget.TERMINAL -> onTerminalInput(ch.toString())
            UrxrKeyboardTarget.HELIX_UI -> keySink?.dispatchChar(ch)
        }
    }

    fun sendKeyboardBackspace() {
        when (_state.value.keyboardTarget) {
            UrxrKeyboardTarget.MOONLIGHT -> sendMoonlightKeyCode(KEYCODE_DEL)
            UrxrKeyboardTarget.TERMINAL -> onTerminalInput("\u007f")
            UrxrKeyboardTarget.HELIX_UI -> keySink?.dispatchKeyCode(KEYCODE_DEL, shift = false)
        }
    }

    fun sendKeyboardEnter() {
        when (_state.value.keyboardTarget) {
            UrxrKeyboardTarget.MOONLIGHT -> sendMoonlightKeyCode(KEYCODE_ENTER)
            UrxrKeyboardTarget.TERMINAL -> onTerminalSpecialKey(SpecialTerminalKey.ENTER)
            UrxrKeyboardTarget.HELIX_UI -> keySink?.dispatchKeyCode(KEYCODE_ENTER, shift = false)
        }
    }

    fun sendKeyboardEscape() {
        when (_state.value.keyboardTarget) {
            UrxrKeyboardTarget.MOONLIGHT -> sendMoonlightKeyCode(KEYCODE_ESCAPE)
            UrxrKeyboardTarget.TERMINAL -> onTerminalSpecialKey(SpecialTerminalKey.ESC)
            UrxrKeyboardTarget.HELIX_UI -> keySink?.dispatchKeyCode(KEYCODE_ESCAPE, shift = false)
        }
    }

    private fun sendMoonlightKeyCode(androidKeyCode: Int) {
        val code = KeyboardTranslator.translate(androidKeyCode)
        if (code.toInt() == 0) return
        onStreamInput(StreamInputEvent.Key(code, StreamInputEvent.Key.ACTION_DOWN, 0))
        onStreamInput(StreamInputEvent.Key(code, StreamInputEvent.Key.ACTION_UP, 0))
    }

    private fun reconcileTarget(emitBoundaryHaptic: Boolean) {
        val current = _state.value
        val previous = current.pointerTarget
        val next = targetAt(current.xPx, current.yPx, current.keyboardVisible, current.cheatSheetVisible)
        if (previous == next) return
        _state.value = current.copy(pointerTarget = next)
        handleTargetTransition(previous, next, current.xPx, current.yPx, emitBoundaryHaptic)
    }

    private fun handleTargetTransition(
        previous: UrxrPointerTarget,
        next: UrxrPointerTarget,
        xPx: Float,
        yPx: Float,
        emitBoundaryHaptic: Boolean,
    ) {
        scrollResidualX = 0f
        scrollResidualY = 0f
        if (emitBoundaryHaptic) {
            onBoundaryCrossHaptic()
        }
        when (next) {
            UrxrPointerTarget.MOONLIGHT -> {
                if (helixHoverEntered) {
                    motionSink?.dispatch(UrxrSyntheticMotion(UrxrSyntheticMotionKind.HOVER_EXIT, xPx, yPx))
                    helixHoverEntered = false
                }
                sendMoonlightPosition(xPx, yPx)
            }
            UrxrPointerTarget.HELIX_UI -> {
                if (previous == UrxrPointerTarget.MOONLIGHT) {
                    helixHoverEntered = false
                }
                dispatchHelixHover(xPx, yPx)
            }
        }
    }

    private fun dispatchHelixHover(xPx: Float, yPx: Float) {
        val sink = motionSink ?: return
        if (!helixHoverEntered) {
            sink.dispatch(UrxrSyntheticMotion(UrxrSyntheticMotionKind.HOVER_ENTER, xPx, yPx))
            helixHoverEntered = true
        }
        sink.dispatch(UrxrSyntheticMotion(UrxrSyntheticMotionKind.HOVER_MOVE, xPx, yPx))
    }

    private fun sendMoonlightPosition(xPx: Float, yPx: Float) {
        val rect = moonlightBounds ?: return
        if (rect.isEmpty) return
        val normX = ((xPx - rect.left) / rect.width).coerceIn(0f, 1f)
        val normY = ((yPx - rect.top) / rect.height).coerceIn(0f, 1f)
        val rx = (normX * remoteDesktopWidth).roundToInt().coerceIn(0, remoteDesktopWidth - 1).toShort()
        val ry = (normY * remoteDesktopHeight).roundToInt().coerceIn(0, remoteDesktopHeight - 1).toShort()
        onStreamInput(
            StreamInputEvent.MousePosition(
                x = rx,
                y = ry,
                referenceWidth = remoteDesktopWidth.toShort(),
                referenceHeight = remoteDesktopHeight.toShort(),
            ),
        )
    }

    private fun targetAt(
        xPx: Float,
        yPx: Float,
        keyboardVisible: Boolean,
        cheatSheetVisible: Boolean,
    ): UrxrPointerTarget {
        if (keyboardVisible || cheatSheetVisible) return UrxrPointerTarget.HELIX_UI
        val rect = moonlightBounds
        return if (moonlightStreamActive && rect != null && rect.contains(xPx, yPx)) {
            UrxrPointerTarget.MOONLIGHT
        } else {
            UrxrPointerTarget.HELIX_UI
        }
    }

    private fun maxCoord(dimensionPx: Float): Float = (dimensionPx - 1f).coerceAtLeast(0f)

    companion object {
        private const val DEFAULT_DOCK_CENTER_Y_PX = 40f
        private const val SCROLL_EPSILON = 0.01f
        private const val MOONLIGHT_SCROLL_UNITS_PER_PX = 4f
        private const val HELIX_PX_PER_SCROLL_NOTCH = 48f
        private const val MAX_SCROLL_NOTCHES = 8f

        // Android KeyEvent literals kept as constants so pure JVM unit tests need no Android runtime stubs.
        internal const val KEYCODE_BACK = 4
        internal const val KEYCODE_ENTER = 66
        internal const val KEYCODE_DEL = 67
        internal const val KEYCODE_ESCAPE = 111
    }
}

/** Pure ASCII-to-Android keyCode helper for fallback key injection. */
internal fun androidKeyCodeForAscii(ch: Char): Int = when (ch) {
    in 'a'..'z' -> 29 + (ch - 'a')
    in 'A'..'Z' -> 29 + (ch - 'A')
    in '0'..'9' -> 7 + (ch - '0')
    ' ' -> 62
    '-', '_' -> 69
    '=', '+' -> 70
    ',', '<' -> 55
    '.', '>' -> 56
    '/', '?' -> 76
    ';', ':' -> 74
    '\'', '"' -> 75
    '[', '{' -> 71
    ']', '}' -> 72
    '\\', '|' -> 73
    '`', '~' -> 68
    '@' -> 77
    '\n' -> UrxrCursorController.KEYCODE_ENTER
    else -> 0
}

/** Injects synthetic hover, touch, right-click and wheel `MotionEvent`s into a Presentation [Window]. */
class PresentationWindowMotionSink(private val window: Window) : PresentationMotionSink {
    private var activeDownTimeMs: Long = 0L

    override fun dispatch(motion: UrxrSyntheticMotion) {
        val decor = window.decorView
        val now = SystemClock.uptimeMillis()
        when (motion.kind) {
            UrxrSyntheticMotionKind.HOVER_ENTER ->
                dispatchMouseGeneric(decor, now, MotionEvent.ACTION_HOVER_ENTER, motion.x, motion.y)
            UrxrSyntheticMotionKind.HOVER_MOVE ->
                dispatchMouseGeneric(decor, now, MotionEvent.ACTION_HOVER_MOVE, motion.x, motion.y)
            UrxrSyntheticMotionKind.HOVER_EXIT ->
                dispatchMouseGeneric(decor, now, MotionEvent.ACTION_HOVER_EXIT, motion.x, motion.y)
            UrxrSyntheticMotionKind.SCROLL -> {
                val props = arrayOf(
                    MotionEvent.PointerProperties().apply {
                        id = 0
                        toolType = MotionEvent.TOOL_TYPE_MOUSE
                    },
                )
                val coords = arrayOf(
                    MotionEvent.PointerCoords().apply {
                        x = motion.x
                        y = motion.y
                        setAxisValue(MotionEvent.AXIS_VSCROLL, motion.vScroll)
                        setAxisValue(MotionEvent.AXIS_HSCROLL, motion.hScroll)
                    },
                )
                val event = MotionEvent.obtain(
                    now,
                    now,
                    MotionEvent.ACTION_SCROLL,
                    1,
                    props,
                    coords,
                    0,
                    0,
                    1f,
                    1f,
                    0,
                    0,
                    InputDevice.SOURCE_MOUSE,
                    0,
                )
                try {
                    decor.dispatchGenericMotionEvent(event)
                } finally {
                    event.recycle()
                }
            }
            UrxrSyntheticMotionKind.DOWN -> {
                activeDownTimeMs = now
                dispatchFingerTouch(decor, activeDownTimeMs, now, MotionEvent.ACTION_DOWN, motion.x, motion.y, 1f)
            }
            UrxrSyntheticMotionKind.MOVE -> {
                val down = if (activeDownTimeMs > 0L) activeDownTimeMs else now
                dispatchFingerTouch(decor, down, now, MotionEvent.ACTION_MOVE, motion.x, motion.y, 1f)
            }
            UrxrSyntheticMotionKind.UP -> {
                val down = if (activeDownTimeMs > 0L) activeDownTimeMs else now
                activeDownTimeMs = 0L
                dispatchFingerTouch(decor, down, now, MotionEvent.ACTION_UP, motion.x, motion.y, 0f)
            }
            UrxrSyntheticMotionKind.RIGHT_CLICK -> {
                dispatchSecondaryClick(decor, now, motion.x, motion.y)
            }
        }
    }

    private fun dispatchMouseGeneric(
        decor: android.view.View,
        timeMs: Long,
        action: Int,
        xPx: Float,
        yPx: Float,
    ) {
        val props = arrayOf(
            MotionEvent.PointerProperties().apply {
                id = 0
                toolType = MotionEvent.TOOL_TYPE_MOUSE
            },
        )
        val coords = arrayOf(
            MotionEvent.PointerCoords().apply {
                x = xPx
                y = yPx
                pressure = 0f
                size = 1f
            },
        )
        val event = MotionEvent.obtain(
            timeMs,
            timeMs,
            action,
            1,
            props,
            coords,
            0,
            0,
            1f,
            1f,
            0,
            0,
            InputDevice.SOURCE_MOUSE,
            0,
        )
        try {
            decor.dispatchGenericMotionEvent(event)
        } finally {
            event.recycle()
        }
    }

    private fun dispatchFingerTouch(
        decor: android.view.View,
        downTimeMs: Long,
        eventTimeMs: Long,
        action: Int,
        xPx: Float,
        yPx: Float,
        pressureValue: Float,
    ) {
        val props = arrayOf(
            MotionEvent.PointerProperties().apply {
                id = 0
                toolType = MotionEvent.TOOL_TYPE_FINGER
            },
        )
        val coords = arrayOf(
            MotionEvent.PointerCoords().apply {
                x = xPx
                y = yPx
                pressure = pressureValue
                size = 1f
            },
        )
        val event = MotionEvent.obtain(
            downTimeMs,
            eventTimeMs,
            action,
            1,
            props,
            coords,
            0,
            0,
            1f,
            1f,
            0,
            0,
            InputDevice.SOURCE_TOUCHSCREEN,
            0,
        )
        try {
            decor.dispatchTouchEvent(event)
        } finally {
            event.recycle()
        }
    }

    private fun dispatchSecondaryClick(decor: android.view.View, timeMs: Long, xPx: Float, yPx: Float) {
        val props = arrayOf(
            MotionEvent.PointerProperties().apply {
                id = 0
                toolType = MotionEvent.TOOL_TYPE_MOUSE
            },
        )
        val downCoords = arrayOf(
            MotionEvent.PointerCoords().apply {
                x = xPx
                y = yPx
                pressure = 1f
                size = 1f
            },
        )
        val down = MotionEvent.obtain(
            timeMs,
            timeMs,
            MotionEvent.ACTION_DOWN,
            1,
            props,
            downCoords,
            0,
            MotionEvent.BUTTON_SECONDARY,
            1f,
            1f,
            0,
            0,
            InputDevice.SOURCE_MOUSE,
            0,
        )
        val up = MotionEvent.obtain(
            timeMs,
            timeMs,
            MotionEvent.ACTION_UP,
            1,
            props,
            downCoords,
            0,
            0,
            1f,
            1f,
            0,
            0,
            InputDevice.SOURCE_MOUSE,
            0,
        )
        try {
            decor.dispatchTouchEvent(down)
            decor.dispatchTouchEvent(up)
        } finally {
            down.recycle()
            up.recycle()
        }
    }
}

/** Dispatches synthetic key events from the on-glasses keyboard and thumb Back zone into a Presentation [Window]. */
class PresentationWindowKeySink(private val window: Window) : PresentationKeySink {
    override fun dispatchKeyCode(keyCode: Int, shift: Boolean): Boolean {
        if (keyCode == 0) return false
        val now = SystemClock.uptimeMillis()
        val meta = if (shift) KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON else 0
        val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, meta)
        val up = KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0, meta)
        val handledDown = window.decorView.dispatchKeyEvent(down)
        val handledUp = window.decorView.dispatchKeyEvent(up)
        return handledDown || handledUp
    }

    override fun dispatchChar(ch: Char): Boolean {
        val events = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(charArrayOf(ch))
        if (events != null && events.isNotEmpty()) {
            var any = false
            for (event in events) {
                if (window.decorView.dispatchKeyEvent(event)) any = true
            }
            return any
        }
        return dispatchKeyCode(androidKeyCodeForAscii(ch), ch.isUpperCase())
    }
}

/** Shared cursor controller between `PixelTrackpadDeck` (phone) and `UrxrExternalCockpit` (Presentation). */
val LocalUrxrCursorController = staticCompositionLocalOf<UrxrCursorController?> { null }

/**
 * Top-most Presentation cursor overlay. Subscribes only to [UrxrCursorState.isLocalCursorVisible]
 * during composition and reads `(xPx, yPx)` inside [Modifier.graphicsLayer] so high-rate cursor moves
 * relocate the hardware layer with zero parent or child recompositions.
 */
@Composable
fun UrxrCursorOverlay(
    cursorStateFlow: StateFlow<UrxrCursorState>,
    modifier: Modifier = Modifier,
) {
    TrackRecomposition("UrxrCursorOverlay")
    val isVisible by cursorStateFlow.collectSlice { it.isLocalCursorVisible }
    if (!isVisible) return

    // Collect the State wrapper without delegating `.value` in composition so moves run only in graphicsLayer.
    val cursorStateHolder = cursorStateFlow.collectAsState()
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    val padPx = with(LocalDensity.current) { 8.dp.toPx() }
    val arrowLength = with(LocalDensity.current) { 22.dp.toPx() }
    val arrowWing = with(LocalDensity.current) { 14.dp.toPx() }
    val tailIndent = with(LocalDensity.current) { 9.dp.toPx() }
    val haloRadius = with(LocalDensity.current) { 6.dp.toPx() }
    val strokeWidth = with(LocalDensity.current) { 3.dp.toPx() }
    val arrowPath = remember(padPx, arrowLength, arrowWing, tailIndent) {
        Path().apply {
            moveTo(padPx, padPx)
            lineTo(padPx, padPx + arrowLength)
            lineTo(padPx + arrowWing * 0.45f, padPx + arrowLength - tailIndent * 0.55f)
            lineTo(padPx + arrowWing, padPx + arrowLength * 0.72f)
            close()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { viewportSize = it },
    ) {
        Canvas(
            modifier = Modifier
                .size(36.dp)
                .graphicsLayer {
                    val s = cursorStateHolder.value
                    val maxX = viewportSize.width.toFloat().coerceAtLeast(0f)
                    val maxY = viewportSize.height.toFloat().coerceAtLeast(0f)
                    translationX = s.xPx.coerceIn(0f, maxX) - padPx
                    translationY = s.yPx.coerceIn(0f, maxY) - padPx
                },
        ) {
            drawPath(
                path = arrowPath,
                color = HelixPanel,
                style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            drawPath(path = arrowPath, color = HelixAction)
            drawCircle(
                color = HelixAction.copy(alpha = 0.28f),
                radius = haloRadius,
                center = Offset(padPx, padPx),
            )
        }
    }
}

/** Snapshot overload for callers or previews with a static [UrxrCursorState]. */
@Composable
fun UrxrCursorOverlay(
    state: UrxrCursorState,
    modifier: Modifier = Modifier,
) {
    if (!state.isLocalCursorVisible) return
    Canvas(modifier = modifier.fillMaxSize()) {
        val tipX = state.xPx.coerceIn(0f, size.width)
        val tipY = state.yPx.coerceIn(0f, size.height)
        val arrowLength = 22.dp.toPx()
        val arrowWing = 14.dp.toPx()
        val tailIndent = 9.dp.toPx()
        val path = Path().apply {
            moveTo(tipX, tipY)
            lineTo(tipX, tipY + arrowLength)
            lineTo(tipX + arrowWing * 0.45f, tipY + arrowLength - tailIndent * 0.55f)
            lineTo(tipX + arrowWing, tipY + arrowLength * 0.72f)
            close()
        }
        drawPath(
            path = path,
            color = HelixPanel,
            style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawPath(path = path, color = HelixAction)
        drawCircle(
            color = HelixAction.copy(alpha = 0.28f),
            radius = 6.dp.toPx(),
            center = Offset(tipX, tipY),
        )
    }
}
