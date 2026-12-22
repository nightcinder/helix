package com.onyxlens.helix.ui.spatial

import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.onyxlens.helix.R
import com.onyxlens.helix.core.model.StreamInputEvent
import com.onyxlens.helix.ui.state.DashboardUiState
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.SpatialViewModel
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalUiState
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.theme.CockpitOutlineSubtle
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonSize
import com.onyxlens.helix.ui.theme.HelixButtonVariant
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Eyes-free thumb edge zones (DESIGN.md: 56dp minimum target on URXR trackpad deck). */
private val EdgeBandSize = 56.dp

/** Top-end clearance so the host screen's exit button overlay stays tappable without triggering Dock. */
private val TopEndClearWidth = 180.dp
private val TopEndClearHeight = 72.dp

/** Sanity bounds for the per-axis cursor gain, so a stale or nonsense viewport cannot make the pointer unusable. */
private const val MIN_AXIS_GAIN = 0.25f
private const val MAX_AXIS_GAIN = 8f

/**
 * Per-axis cursor gain for the eyes-free deck.
 *
 * A trackpad maps pad travel onto display travel, but the phone pad and the glasses Presentation have different
 * shapes (a portrait phone drives a landscape or ultrawide display). One fixed gain therefore moves the cursor a
 * different fraction of the screen per finger pixel on each axis: on a 1080x2400 phone driving a 1920x1080 display,
 * vertical finger movement is about 3.5x as sensitive as horizontal, so ordinary finger tremor becomes visible
 * cursor jitter. Deriving one gain per axis from the two viewports makes a full swipe across the pad cross the
 * display in both directions and keeps the two axes equally sensitive.
 */
fun trackpadCursorGains(
    padWidthPx: Float,
    padHeightPx: Float,
    viewportWidthPx: Float,
    viewportHeightPx: Float,
): Pair<Float, Float> {
    if (padWidthPx <= 0f || padHeightPx <= 0f || viewportWidthPx <= 0f || viewportHeightPx <= 0f) {
        return TrackpadGestureMachine.DEFAULT_CURSOR_GAIN to TrackpadGestureMachine.DEFAULT_CURSOR_GAIN
    }
    fun gain(padPx: Float, viewportPx: Float): Float =
        (viewportPx / padPx).takeIf { it.isFinite() }?.coerceIn(MIN_AXIS_GAIN, MAX_AXIS_GAIN)
            ?: TrackpadGestureMachine.DEFAULT_CURSOR_GAIN
    return gain(padWidthPx, viewportWidthPx) to gain(padHeightPx, viewportHeightPx)
}

enum class TrackpadEdgeZone {
    NONE,
    LEFT_BACK,
    RIGHT_DOCK,
    BOTTOM_KEYBOARD,
}

/** Pure thumb-edge classifier for the eyes-free trackpad deck. */
fun classifyTrackpadEdgeZone(
    xPx: Float,
    yPx: Float,
    widthPx: Float,
    heightPx: Float,
    edgeBandPx: Float,
    topEndClearWidthPx: Float = 0f,
    topEndClearHeightPx: Float = 0f,
): TrackpadEdgeZone {
    if (widthPx <= 0f || heightPx <= 0f || edgeBandPx <= 0f) return TrackpadEdgeZone.NONE
    if (yPx >= heightPx - edgeBandPx) return TrackpadEdgeZone.BOTTOM_KEYBOARD
    if (xPx <= edgeBandPx) return TrackpadEdgeZone.LEFT_BACK
    if (xPx >= widthPx - edgeBandPx) {
        val inTopEndExit = yPx < topEndClearHeightPx && xPx >= widthPx - topEndClearWidthPx
        return if (inTopEndExit) TrackpadEdgeZone.NONE else TrackpadEdgeZone.RIGHT_DOCK
    }
    return TrackpadEdgeZone.NONE
}

sealed interface TrackpadAction {
    data class MoveCursor(val dxPx: Float, val dyPx: Float) : TrackpadAction
    data object LeftClick : TrackpadAction
    data object RightClick : TrackpadAction
    data class Scroll(val dxPx: Float, val dyPx: Float) : TrackpadAction
    data class SetCheatSheet(val visible: Boolean) : TrackpadAction
    data object EdgeBack : TrackpadAction
    data object EdgeDock : TrackpadAction
    data object EdgeKeyboard : TrackpadAction
    data object HapticTick : TrackpadAction
}

/**
 * Pure multi-touch gesture and edge-zone state machine for `PixelTrackpadDeck`.
 *
 * - 1-finger move -> [TrackpadAction.MoveCursor]
 * - 1-finger tap -> [TrackpadAction.LeftClick]
 * - 1-finger still rest for [REST_CHEAT_SHEET_MS] -> [TrackpadAction.SetCheatSheet] (`true` while held, `false` on drag/release)
 * - 2-finger drag -> [TrackpadAction.Scroll]
 * - 2-finger tap -> [TrackpadAction.RightClick]
 * - Thumb touch/inward-swipe in left, right or bottom edge band -> [TrackpadAction.EdgeBack],
 *   [TrackpadAction.EdgeDock], or [TrackpadAction.EdgeKeyboard]
 */
class TrackpadGestureMachine(
    private val viewportWidthPx: Float,
    private val viewportHeightPx: Float,
    private val edgeBandPx: Float,
    private val tapSlopPx: Float,
    private val topEndClearWidthPx: Float = 0f,
    private val topEndClearHeightPx: Float = 0f,
    private val cursorGainX: Float = DEFAULT_CURSOR_GAIN,
    private val cursorGainY: Float = cursorGainX,
) {
    private var startX = 0f
    private var startY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var startMs = 0L

    private var edgeZone = TrackpadEdgeZone.NONE
    private var edgeTriggered = false

    private var sawTwoFingers = false
    private var twoFingerStartMs = 0L
    private var twoFingerStartCx = 0f
    private var twoFingerStartCy = 0f
    private var lastCentroidX = 0f
    private var lastCentroidY = 0f
    private var twoFingerScrolled = false

    private var movedOneFinger = false
    private var cheatSheetShown = false

    fun onFirstDown(xPx: Float, yPx: Float, uptimeMs: Long) {
        startX = xPx
        startY = yPx
        lastX = xPx
        lastY = yPx
        startMs = uptimeMs
        edgeZone = classifyTrackpadEdgeZone(
            xPx = xPx,
            yPx = yPx,
            widthPx = viewportWidthPx,
            heightPx = viewportHeightPx,
            edgeBandPx = edgeBandPx,
            topEndClearWidthPx = topEndClearWidthPx,
            topEndClearHeightPx = topEndClearHeightPx,
        )
        edgeTriggered = false
        sawTwoFingers = false
        twoFingerScrolled = false
        movedOneFinger = false
        cheatSheetShown = false
    }

    /** Milliseconds remaining before a stationary single finger in the main pad reveals the glasses cheat sheet. */
    fun remainingRestMs(nowMs: Long): Long? {
        if (edgeZone != TrackpadEdgeZone.NONE || sawTwoFingers || movedOneFinger || cheatSheetShown) {
            return null
        }
        val elapsed = (nowMs - startMs).coerceAtLeast(0L)
        return (REST_CHEAT_SHEET_MS - elapsed).coerceAtLeast(0L)
    }

    fun triggerRestCheatSheet(onAction: (TrackpadAction) -> Unit) {
        if (edgeZone != TrackpadEdgeZone.NONE || sawTwoFingers || movedOneFinger || cheatSheetShown) return
        cheatSheetShown = true
        onAction(TrackpadAction.HapticTick)
        onAction(TrackpadAction.SetCheatSheet(true))
    }

    fun onPointerEvent(
        pressedPositions: List<Pair<Float, Float>>,
        uptimeMs: Long,
        onAction: (TrackpadAction) -> Unit,
    ) {
        if (pressedPositions.isEmpty()) return

        if (pressedPositions.size >= 2) {
            val cx = (pressedPositions[0].first + pressedPositions[1].first) / 2f
            val cy = (pressedPositions[0].second + pressedPositions[1].second) / 2f
            if (!sawTwoFingers) {
                sawTwoFingers = true
                twoFingerStartMs = uptimeMs
                twoFingerStartCx = cx
                twoFingerStartCy = cy
                lastCentroidX = cx
                lastCentroidY = cy
                if (cheatSheetShown) {
                    cheatSheetShown = false
                    onAction(TrackpadAction.SetCheatSheet(false))
                }
                return
            }
            val totalDist = hypot(cx - twoFingerStartCx, cy - twoFingerStartCy)
            if (!twoFingerScrolled && totalDist > tapSlopPx) {
                twoFingerScrolled = true
            }
            if (twoFingerScrolled) {
                val dx = cx - lastCentroidX
                val dy = cy - lastCentroidY
                if (dx != 0f || dy != 0f) {
                    onAction(TrackpadAction.Scroll(dx, dy))
                }
            }
            lastCentroidX = cx
            lastCentroidY = cy
            return
        }

        if (sawTwoFingers) {
            // One finger remains while lifting out of a two-finger gesture; ignore trailing single-finger drift.
            return
        }

        val (x, y) = pressedPositions[0]
        if (edgeZone != TrackpadEdgeZone.NONE) {
            if (!edgeTriggered && isInwardEdgeSwipe(edgeZone, startX, startY, x, y, tapSlopPx)) {
                edgeTriggered = true
                emitEdgeAction(edgeZone, onAction)
            }
            lastX = x
            lastY = y
            return
        }

        val distFromStart = hypot(x - startX, y - startY)
        if (!movedOneFinger && distFromStart > tapSlopPx) {
            movedOneFinger = true
            if (cheatSheetShown) {
                cheatSheetShown = false
                onAction(TrackpadAction.SetCheatSheet(false))
            }
        }
        if (movedOneFinger) {
            val dx = (x - lastX) * cursorGainX
            val dy = (y - lastY) * cursorGainY
            if (dx != 0f || dy != 0f) {
                onAction(TrackpadAction.MoveCursor(dx, dy))
            }
        }
        lastX = x
        lastY = y
    }

    fun onAllReleased(uptimeMs: Long, onAction: (TrackpadAction) -> Unit) {
        if (cheatSheetShown) {
            cheatSheetShown = false
            onAction(TrackpadAction.SetCheatSheet(false))
            return
        }
        if (sawTwoFingers) {
            if (!twoFingerScrolled && (uptimeMs - twoFingerStartMs) <= TWO_FINGER_TAP_MAX_MS) {
                onAction(TrackpadAction.HapticTick)
                onAction(TrackpadAction.RightClick)
            }
            return
        }
        if (edgeZone != TrackpadEdgeZone.NONE) {
            if (!edgeTriggered && (uptimeMs - startMs) <= TAP_MAX_MS) {
                edgeTriggered = true
                emitEdgeAction(edgeZone, onAction)
            }
            return
        }
        if (!movedOneFinger && (uptimeMs - startMs) <= TAP_MAX_MS) {
            onAction(TrackpadAction.HapticTick)
            onAction(TrackpadAction.LeftClick)
        }
    }

    fun onCancel(onAction: (TrackpadAction) -> Unit) {
        if (cheatSheetShown) {
            cheatSheetShown = false
            onAction(TrackpadAction.SetCheatSheet(false))
        }
    }

    private fun isInwardEdgeSwipe(
        zone: TrackpadEdgeZone,
        sx: Float,
        sy: Float,
        x: Float,
        y: Float,
        slop: Float,
    ): Boolean = when (zone) {
        TrackpadEdgeZone.LEFT_BACK -> (x - sx) >= slop
        TrackpadEdgeZone.RIGHT_DOCK -> (sx - x) >= slop
        TrackpadEdgeZone.BOTTOM_KEYBOARD -> (sy - y) >= slop
        TrackpadEdgeZone.NONE -> false
    }

    private fun emitEdgeAction(zone: TrackpadEdgeZone, onAction: (TrackpadAction) -> Unit) {
        when (zone) {
            TrackpadEdgeZone.LEFT_BACK -> {
                onAction(TrackpadAction.HapticTick)
                onAction(TrackpadAction.EdgeBack)
            }
            TrackpadEdgeZone.RIGHT_DOCK -> {
                onAction(TrackpadAction.HapticTick)
                onAction(TrackpadAction.EdgeDock)
            }
            TrackpadEdgeZone.BOTTOM_KEYBOARD -> {
                onAction(TrackpadAction.HapticTick)
                onAction(TrackpadAction.EdgeKeyboard)
            }
            TrackpadEdgeZone.NONE -> Unit
        }
    }

    companion object {
        const val REST_CHEAT_SHEET_MS = 1000L
        const val TAP_MAX_MS = 320L
        const val TWO_FINGER_TAP_MAX_MS = 360L
        const val DEFAULT_CURSOR_GAIN = 1.6f
    }
}

/** Tracks Volume-Down key holds so long-pressing Volume-Down fires recenter once per press. */
class VolumeDownHoldTracker(private val holdThresholdMs: Long = DEFAULT_HOLD_MS) {
    private var downStartMs: Long? = null
    private var firedForCurrentPress = false

    fun onKeyDown(keyCode: Int, eventTimeMs: Long, isLongPressFlag: Boolean, onRecenter: () -> Unit): Boolean {
        if (keyCode != KEYCODE_VOLUME_DOWN) return false
        val start = downStartMs
        if (start == null) {
            downStartMs = eventTimeMs
            firedForCurrentPress = false
        }
        val heldLongEnough = start != null && (eventTimeMs - start) >= holdThresholdMs
        if (!firedForCurrentPress && (isLongPressFlag || heldLongEnough)) {
            firedForCurrentPress = true
            onRecenter()
        }
        return true
    }

    fun onKeyUp(keyCode: Int): Boolean {
        if (keyCode != KEYCODE_VOLUME_DOWN) return false
        downStartMs = null
        firedForCurrentPress = false
        return true
    }

    companion object {
        const val DEFAULT_HOLD_MS = 500L
        internal const val KEYCODE_VOLUME_DOWN = 25
    }
}

/**
 * Eyes-free full-screen phone trackpad for URXR glasses (`docs/media-native-design.md` §2.4.1).
 *
 * The user wears the glasses and does not read the phone screen: the entire phone surface is one continuous
 * pad with no on-phone buttons or mode switches. Gestures drive [UrxrCursorController] on the Presentation,
 * which routes by cursor position between Helix UI and the Moonlight stream.
 */
@Composable
fun PixelTrackpadDeck(
    streamViewModel: StreamViewModel,
    terminalViewModel: TerminalViewModel,
    dashboardViewModel: DashboardViewModel,
    spatialViewModel: SpatialViewModel,
    modifier: Modifier = Modifier,
    cursorController: UrxrCursorController? = LocalUrxrCursorController.current,
) {
    val view = LocalView.current
    val density = LocalDensity.current
    val focusRequester = remember { FocusRequester() }
    val volumeTracker = remember { VolumeDownHoldTracker() }

    val edgeBandPx = with(density) { EdgeBandSize.toPx() }
    val topEndClearWidthPx = with(density) { TopEndClearWidth.toPx() }
    // The exit button starts below the status bar, so the edge zone it must stay clear of moves down with it.
    val topEndClearHeightPx = with(density) { TopEndClearHeight.toPx() } + WindowInsets.statusBars.getTop(density)

    val currentController = rememberUpdatedState(cursorController)
    val screenshot = LocalUrxrScreenshot.current
    val currentStreamVm = rememberUpdatedState(streamViewModel)
    val currentSpatialVm = rememberUpdatedState(spatialViewModel)

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    val dispatchAction: (TrackpadAction) -> Unit = { action ->
        val controller = currentController.value
        val streamVm = currentStreamVm.value
        when (action) {
            is TrackpadAction.MoveCursor -> {
                if (controller != null) {
                    controller.moveBy(action.dxPx, action.dyPx)
                } else {
                    val dx = action.dxPx.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                    val dy = action.dyPx.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                    streamVm.sendInput(StreamInputEvent.MouseMove(dx, dy))
                }
            }
            TrackpadAction.LeftClick -> {
                if (controller != null) {
                    controller.click()
                } else {
                    streamVm.sendInput(StreamInputEvent.MouseButton(StreamInputEvent.MouseButton.BUTTON_LEFT, true))
                    streamVm.sendInput(StreamInputEvent.MouseButton(StreamInputEvent.MouseButton.BUTTON_LEFT, false))
                }
            }
            TrackpadAction.RightClick -> {
                if (controller != null) {
                    controller.rightClick()
                } else {
                    streamVm.sendInput(StreamInputEvent.MouseButton(StreamInputEvent.MouseButton.BUTTON_RIGHT, true))
                    streamVm.sendInput(StreamInputEvent.MouseButton(StreamInputEvent.MouseButton.BUTTON_RIGHT, false))
                }
            }
            is TrackpadAction.Scroll -> {
                if (controller != null) {
                    controller.scroll(action.dxPx, action.dyPx)
                } else {
                    val unitsY = (action.dyPx * 4f).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                    if (unitsY.toInt() != 0) streamVm.sendInput(StreamInputEvent.HighResScroll(unitsY))
                }
            }
            is TrackpadAction.SetCheatSheet -> controller?.setCheatSheetVisible(action.visible)
            TrackpadAction.EdgeBack -> controller?.performBack()
            TrackpadAction.EdgeDock -> controller?.focusDock()
            TrackpadAction.EdgeKeyboard -> controller?.toggleKeyboard()
            TrackpadAction.HapticTick -> view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .focusRequester(focusRequester)
            .focusable()
            .semantics {
                contentDescription = "Eyes-free trackpad deck"
            }
            .onPreviewKeyEvent { event ->
                val native = event.nativeKeyEvent
                when (event.type) {
                    KeyEventType.KeyDown -> volumeTracker.onKeyDown(
                        keyCode = event.key.nativeKeyCode,
                        eventTimeMs = native.eventTime,
                        isLongPressFlag = (native.flags and KeyEvent.FLAG_LONG_PRESS) != 0,
                        onRecenter = {
                            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            currentSpatialVm.value.recenter3Dof()
                            currentController.value?.recenter()
                        },
                    )
                    KeyEventType.KeyUp -> volumeTracker.onKeyUp(event.key.nativeKeyCode)
                    else -> false
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        // Buttons are siblings of the gesture target, so a button tap never moves or clicks the glasses cursor.
        Box(
            Modifier.matchParentSize().pointerInput(edgeBandPx, topEndClearWidthPx, topEndClearHeightPx) {
                eyesFreePadGestures(
                    edgeBandPx = edgeBandPx,
                    topEndClearWidthPx = topEndClearWidthPx,
                    topEndClearHeightPx = topEndClearHeightPx,
                    cursorGains = {
                        val viewport = currentController.value?.state?.value
                        if (viewport != null) {
                            trackpadCursorGains(
                                padWidthPx = size.width.toFloat(),
                                padHeightPx = size.height.toFloat(),
                                viewportWidthPx = viewport.viewportWidthPx,
                                viewportHeightPx = viewport.viewportHeightPx,
                            )
                        } else {
                            TrackpadGestureMachine.DEFAULT_CURSOR_GAIN to
                                TrackpadGestureMachine.DEFAULT_CURSOR_GAIN
                        }
                    },
                    onAction = dispatchAction,
                )
            },
        )
        // Subtle 1dp edge-band guide lines only (non-interactive, decorative tone per DESIGN.md).
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stroke = 1.dp.toPx()
            val inset = edgeBandPx
            if (size.width > inset * 2f && size.height > inset * 2f) {
                drawLine(
                    color = CockpitOutlineSubtle,
                    start = Offset(inset, inset),
                    end = Offset(inset, size.height - inset),
                    strokeWidth = stroke,
                )
                drawLine(
                    color = CockpitOutlineSubtle,
                    start = Offset(size.width - inset, topEndClearHeightPx.coerceAtLeast(inset)),
                    end = Offset(size.width - inset, size.height - inset),
                    strokeWidth = stroke,
                )
                drawLine(
                    color = CockpitOutlineSubtle,
                    start = Offset(inset, size.height - inset),
                    end = Offset(size.width - inset, size.height - inset),
                    strokeWidth = stroke,
                )
            }
        }

        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Eyes-free trackpad",
                style = MaterialTheme.typography.titleSmall.copy(fontSize = 16.sp, lineHeight = 24.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Text(
                text = "Rest one finger for 1 s to view gestures on glasses",
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }

        if (screenshot?.isAvailable == true) {
            HelixButton(
                label = stringResource(R.string.urxr_capture_action),
                onClick = screenshot::capture,
                modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(8.dp),
                variant = HelixButtonVariant.Secondary,
                size = HelixButtonSize.Large,
                icon = Icons.Default.PhotoCamera,
                pending = screenshot.inProgress,
            )
        }
    }
}

private suspend fun PointerInputScope.eyesFreePadGestures(
    edgeBandPx: Float,
    topEndClearWidthPx: Float,
    topEndClearHeightPx: Float,
    cursorGains: () -> Pair<Float, Float>,
    onAction: (TrackpadAction) -> Unit,
) {
    val tapSlop = viewConfiguration.touchSlop
    awaitEachGesture {
        val first = awaitFirstDown(requireUnconsumed = false)
        first.consume()

        val (cursorGainX, cursorGainY) = cursorGains()
        val machine = TrackpadGestureMachine(
            viewportWidthPx = size.width.toFloat(),
            viewportHeightPx = size.height.toFloat(),
            edgeBandPx = edgeBandPx,
            tapSlopPx = tapSlop,
            topEndClearWidthPx = topEndClearWidthPx,
            topEndClearHeightPx = topEndClearHeightPx,
            cursorGainX = cursorGainX,
            cursorGainY = cursorGainY,
        )
        machine.onFirstDown(first.position.x, first.position.y, first.uptimeMillis)

        var lastEventMs = first.uptimeMillis
        var completed = false
        try {
            while (true) {
                val remainingRest = machine.remainingRestMs(lastEventMs)
                val event = if (remainingRest != null) {
                    if (remainingRest == 0L) {
                        machine.triggerRestCheatSheet(onAction)
                        continue
                    }
                    val timed = withTimeoutOrNull(remainingRest) { awaitPointerEvent() }
                    if (timed == null) {
                        lastEventMs += remainingRest
                        machine.triggerRestCheatSheet(onAction)
                        continue
                    }
                    timed
                } else {
                    awaitPointerEvent()
                }

                val pressed = event.changes.filter { it.pressed }
                val eventMs = event.changes.maxOfOrNull { it.uptimeMillis } ?: lastEventMs
                lastEventMs = eventMs

                if (pressed.isEmpty()) {
                    event.changes.forEach { it.consume() }
                    machine.onAllReleased(eventMs, onAction)
                    completed = true
                    break
                }

                machine.onPointerEvent(
                    pressedPositions = pressed.map { it.position.x to it.position.y },
                    uptimeMs = eventMs,
                    onAction = onAction,
                )
                event.changes.forEach { it.consume() }
            }
        } finally {
            if (!completed) {
                machine.onCancel(onAction)
            }
        }
    }
}
