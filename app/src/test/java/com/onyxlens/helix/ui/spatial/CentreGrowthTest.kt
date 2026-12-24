package com.onyxlens.helix.ui.spatial

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.onyxlens.helix.core.model.StreamResolution
import com.onyxlens.helix.ui.theme.LocalReducedMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The size of the centre panel over time. The panel itself needs a headset; this is only the size it is given. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CentreGrowthTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var streaming by mutableStateOf(false)
    private var watching by mutableStateOf(false)
    private var resolution by mutableStateOf(StreamResolution.WUXGA_1200P)
    private lateinit var panel: CentrePanelState

    private val small = CentreSize(660, 680)
    private val large = CentreSize(1248, 780)
    private val handMade = CentreSize(900, 700)

    private fun show(reduced: Boolean = false) {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalReducedMotion provides reduced) {
                panel = rememberCentrePanel(centreSize(resolution, watching, streaming), watching)
            }
        }
        composeRule.mainClock.advanceTimeByFrame()
    }

    private fun change(thenWaitMs: Long, block: () -> Unit) {
        composeRule.runOnUiThread {
            block()
            Snapshot.sendApplyNotifications()
        }
        composeRule.mainClock.advanceTimeBy(thenWaitMs)
    }

    private fun stream(on: Boolean, thenWaitMs: Long) = change(thenWaitMs) { streaming = on }

    private fun resizeByHand(to: CentreSize) = change(FEW_FRAMES_MS) { panel.onResized(to) }

    private fun assertWidthBetween(from: Int, to: Int) =
        assertTrue("$from < ${panel.size.widthDp} < $to", panel.size.widthDp in (from + 1) until to)

    @Test
    fun aStream_makesItGrow_andTheEndMakesItShrink() {
        show()
        assertEquals(small, panel.size)
        assertFalse(panel.moving)
        stream(on = true, thenWaitMs = PART_OF_GROWTH_MS)
        assertWidthBetween(small.widthDp, large.widthDp)
        assertTrue(panel.moving)
        composeRule.mainClock.advanceTimeBy(LONG_MS)
        assertEquals(large, panel.size)
        assertFalse(panel.moving)
        stream(on = false, thenWaitMs = LONG_MS)
        assertEquals(small, panel.size)
    }

    @Test
    fun aStreamThatFailsWhileItGrows_turnsItAroundWithoutAJump() {
        show()
        stream(on = true, thenWaitMs = PART_OF_GROWTH_MS)
        val before = panel.size.widthDp
        stream(on = false, thenWaitMs = FEW_FRAMES_MS)
        // A jump to either end would be hundreds of dp.
        assertTrue("no jump: $before to ${panel.size.widthDp}", panel.size.widthDp in before - 150..before + 150)
        assertWidthBetween(small.widthDp, large.widthDp)
        composeRule.mainClock.advanceTimeBy(LONG_MS)
        assertEquals(small, panel.size)
    }

    @Test
    fun aStreamThatFailsAtOnceAndStartsAgain_endsLarge() {
        show()
        stream(on = true, thenWaitMs = PART_OF_GROWTH_MS)
        stream(on = false, thenWaitMs = FEW_FRAMES_MS)
        stream(on = true, thenWaitMs = LONG_MS)
        assertEquals(large, panel.size)
    }

    @Test
    fun aStreamThatRunsAlready_startsLarge() {
        streaming = true
        show()
        assertEquals(large, panel.size)
        assertFalse(panel.moving)
    }

    @Test
    fun aSizeSetByHand_holdsUntilAStreamStarts_andGrowsFromThere() {
        show()
        resizeByHand(handMade)
        assertEquals(handMade, panel.size)
        assertFalse(panel.moving)
        composeRule.mainClock.advanceTimeBy(LONG_MS)
        assertEquals(handMade, panel.size)
        stream(on = true, thenWaitMs = PART_OF_GROWTH_MS)
        assertWidthBetween(handMade.widthDp, large.widthDp)
        composeRule.mainClock.advanceTimeBy(LONG_MS)
        assertEquals(large, panel.size)
    }

    @Test
    fun aSizeSetByHandDuringAStream_endsWithTheStream() {
        streaming = true
        show()
        resizeByHand(CentreSize(2000, 1100))
        assertEquals(CentreSize(2000, 1100), panel.size)
        stream(on = false, thenWaitMs = LONG_MS)
        assertEquals(small, panel.size)
        // The size of the hand does not come back with the next stream.
        stream(on = true, thenWaitMs = LONG_MS)
        assertEquals(large, panel.size)
    }

    @Test
    fun aDragThatEndsWhileThePanelMoves_isDropped() {
        show()
        stream(on = true, thenWaitMs = PART_OF_GROWTH_MS)
        resizeByHand(handMade)
        composeRule.mainClock.advanceTimeBy(LONG_MS)
        assertEquals(large, panel.size)
        resizeByHand(handMade)
        assertEquals(handMade, panel.size)
    }

    @Test
    fun watchingAVideo_andBack_isAJump_andForgetsTheHand() {
        show()
        resizeByHand(handMade)
        change(FEW_FRAMES_MS) { watching = true }
        assertEquals(CentreSize(1248, 702), panel.size)
        assertFalse(panel.moving)
        resizeByHand(handMade)
        change(FEW_FRAMES_MS) { watching = false }
        assertEquals(small, panel.size)
    }

    @Test
    fun watchingAVideo_fromAStreamAndBack_isLargeAgain() {
        streaming = true
        show()
        change(FEW_FRAMES_MS) { watching = true }
        assertEquals(CentreSize(1248, 702), panel.size)
        change(FEW_FRAMES_MS) { watching = false }
        assertEquals(large, panel.size)
    }

    @Test
    fun anotherResolution_countsOnlyWhileAStreamRuns() {
        show()
        resizeByHand(handMade)
        change(LONG_MS) { resolution = StreamResolution.HD_1080P }
        assertEquals(handMade, panel.size)
        stream(on = true, thenWaitMs = LONG_MS)
        assertEquals(CentreSize(1386, 780), panel.size)
        resizeByHand(handMade)
        change(LONG_MS) { resolution = StreamResolution.WUXGA_1200P }
        assertEquals(large, panel.size)
    }

    @Test
    fun theDock_changesItsWidthOnceInEachDirection() {
        show()
        fun widthsWhile(on: Boolean): List<Int> {
            stream(on, thenWaitMs = 0)
            return (0..LONG_MS / FRAME_MS).map {
                composeRule.mainClock.advanceTimeByFrame()
                assertTrue("wider than the panel", panel.dockWidthDp <= panel.size.widthDp)
                panel.dockWidthDp
            }.distinct()
        }
        assertEquals(listOf(small.widthDp, large.widthDp), widthsWhile(on = true))
        assertEquals(listOf(small.widthDp), widthsWhile(on = false))
    }

    @Test
    fun withReducedMotion_itJumps_alsoAfterAResizeByHand() {
        show(reduced = true)
        stream(on = true, thenWaitMs = FEW_FRAMES_MS)
        assertEquals(large, panel.size)
        resizeByHand(handMade)
        assertEquals(handMade, panel.size)
        stream(on = false, thenWaitMs = FEW_FRAMES_MS)
        assertEquals(small, panel.size)
        assertFalse(panel.moving)
    }

    private companion object {
        const val PART_OF_GROWTH_MS = CENTRE_GROWTH_MS / 3L
        const val LONG_MS = CENTRE_GROWTH_MS * 2L
        const val FRAME_MS = 16L

        /** To see a change, to act on it and to draw it. */
        const val FEW_FRAMES_MS = 64L
    }
}
