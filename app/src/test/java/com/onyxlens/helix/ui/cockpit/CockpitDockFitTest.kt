package com.onyxlens.helix.ui.cockpit

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamTelemetry
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.ui.panels.OverflowMenuButton
import com.onyxlens.helix.ui.state.StreamUiState
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The narrowest dock of Full Space and the glasses: on a centre panel of 660. */
private const val NARROWEST_DP = 660
private const val WIDEST_DP = 1680

private val TOGGLE_LABELS = listOf("Terminal", "Workspace", "Media", "Alerts", "Home Space")
private val STREAM_LABELS = listOf("Keys", "Clipboard", "Disconnect")
private val BUTTONS = listOf(
    "Stream status",
    "Terminal",
    "Workspace",
    "Media",
    "Alerts, 12 active",
    "Switch to Home Space",
    "Menu",
)

/**
 * The dock of Full Space and of the glasses at every width, with everything on. Native graphics, because only they
 * measure text with a real font.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1800dp-h900dp-mdpi")
class CockpitDockFitTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var widthDp by mutableIntStateOf(NARROWEST_DP)
    private var streaming by mutableStateOf(false)
    private val chip = MutableStateFlow(StreamUiState(selectedHost = TermixHost(id = 1L, name = "core")))

    private fun show(fontScale: Float = 1f) {
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
                HelixTheme {
                    Box(Modifier.width(widthDp.dp)) {
                        CockpitDock(
                            // The place of one more button without a label.
                            leading = { Box(Modifier.size(48.dp)) },
                            streamChipContent = { LiveStreamStatusChip(chip) },
                            onToggleTerminal = {},
                            onToggleWorkspace = {},
                            onToggleMedia = {},
                            alertCount = 12,
                            onOpenAlerts = {},
                            onToggleSpace = {},
                            streamControls = if (streaming) {
                                {
                                    DockRow {
                                        DockActionButton(HelixIcons.Keyboard, "Keys", {}, compact = false)
                                        DockActionButton(HelixIcons.Clipboard, "Clipboard", {}, compact = false)
                                        DockActionButton(HelixIcons.Stop, "Disconnect", {}, compact = false)
                                    }
                                }
                            } else {
                                null
                            },
                            overflow = { OverflowMenuButton(emptyList()) {} },
                        )
                    }
                }
            }
        }
    }

    private fun setWidth(to: Int) {
        composeRule.runOnIdle { widthDp = to }
        composeRule.waitForIdle()
    }

    private fun startStream(fps: Double, rttMs: Int) {
        composeRule.runOnIdle {
            streaming = true
            chip.value = chip.value.copy(
                streamState = StreamConnectionState(status = StreamConnectionStatus.Connected),
                telemetry = StreamTelemetry(fps = fps, rttMs = rttMs),
            )
        }
        composeRule.waitForIdle()
    }

    /** The labels at every width. Those of one kind come together, and once there they stay. */
    private fun labelsPerWidth(kinds: List<List<String>>, buttons: List<String>): Map<Int, Int> {
        var before = 0
        return dockWidths(NARROWEST_DP, WIDEST_DP).associateWith { width ->
            setWidth(width)
            composeRule.assertButtonsInView(buttons, width)
            val drawn = kinds.map { composeRule.drawnLabels(it).size }
            drawn.zip(kinds).forEach { (count, kind) ->
                assertTrue("$count of $kind at $width", count in setOf(0, kind.size))
            }
            assertTrue("labels went away at $width", drawn.sum() >= before)
            before = drawn.sum()
            before
        }
    }

    @Test
    fun idle_everyButtonIsInViewAtEveryWidth_andLabelsShowWhereTheyFit() {
        show()
        val labels = labelsPerWidth(listOf(TOGGLE_LABELS), BUTTONS)
        assertEquals(0, labels.getValue(NARROWEST_DP))
        assertEquals(TOGGLE_LABELS.size, labels.getValue(1120))
    }

    @Test
    fun streaming_everyButtonIsInViewAtEveryWidth_andTheControlsGetTheirLabelsFirst() {
        show()
        startStream(fps = 60.0, rttMs = 9)
        val labels = labelsPerWidth(listOf(STREAM_LABELS, TOGGLE_LABELS), BUTTONS + STREAM_LABELS)
        assertEquals(0, labels.getValue(NARROWEST_DP))
        assertEquals(STREAM_LABELS.size, labels.getValue(1120))
        assertEquals(STREAM_LABELS.size + TOGGLE_LABELS.size, labels.getValue(WIDEST_DP))
    }

    @Test
    fun newNumbersInTheChip_moveNothing() {
        show()
        startStream(fps = 9.0, rttMs = 1)
        val widths = dockWidths(NARROWEST_DP, WIDEST_DP)
        fun dock() = widths.map { width ->
            setWidth(width)
            val places = (BUTTONS + STREAM_LABELS).map(composeRule::buttonSpan)
            composeRule.drawnLabels(STREAM_LABELS + TOGGLE_LABELS) to places
        }
        val before = dock()
        startStream(fps = 120.0, rttMs = 188)
        assertEquals(before, dock())
    }

    @Test
    fun aLongHostName_isCutBeforeAnyButtonIs() {
        chip.value = StreamUiState(selectedHost = TermixHost(id = 1L, name = LONG_NAME))
        show()
        composeRule.assertButtonsInView(BUTTONS, NARROWEST_DP)
        // Something of the name is still there.
        assertEquals(1, composeRule.drawnLabels(listOf("$LONG_NAME · idle")).size)
        startStream(fps = 60.0, rttMs = 9)
        composeRule.assertButtonsInView(BUTTONS + STREAM_LABELS, NARROWEST_DP)
    }

    @Test
    fun largeText_takesTheLabelsAndNoButton() {
        show(fontScale = 1.5f)
        startStream(fps = 60.0, rttMs = 9)
        dockWidths(NARROWEST_DP, WIDEST_DP).forEach { width ->
            setWidth(width)
            composeRule.assertButtonsInView(BUTTONS + STREAM_LABELS, width)
        }
    }

    @Test
    fun narrowerThanItsIcons_theDockTakesMoreRows() {
        show()
        startStream(fps = 60.0, rttMs = 9)
        listOf(600, 480, 360, 240).forEach { width ->
            setWidth(width)
            composeRule.assertButtonsInView(BUTTONS + STREAM_LABELS, width)
        }
    }

    private companion object {
        const val LONG_NAME = "a-workstation-with-a-long-name.example.com"
    }
}
