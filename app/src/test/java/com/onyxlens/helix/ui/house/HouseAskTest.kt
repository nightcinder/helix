package com.onyxlens.helix.ui.house

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import com.onyxlens.helix.house.DoorKind
import com.onyxlens.helix.house.FakeHouse
import com.onyxlens.helix.house.FakeRoomStore
import com.onyxlens.helix.house.HouseRoom
import com.onyxlens.helix.house.HouseTile
import com.onyxlens.helix.house.HouseValue
import com.onyxlens.helix.house.HouseViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The button that opens stands where the one that asked was. Every press here is on that one place, and the clock only
 * moves when the test says so.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w700dp-h800dp")
class HouseAskTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val house = FakeHouse(
        listOf(
            HouseRoom(
                "whole",
                "Whole house",
                listOf(
                    HouseTile.Door("gate", "Gate", DoorKind.DOOR, shut = true),
                    HouseTile.Door("cellar", "Cellar", DoorKind.LOCK, shut = true),
                ),
            ),
        ),
    )

    private var place = Offset.Unspecified

    @Before
    fun show() {
        val model = HouseViewModel(house, flowOf(true), FakeRoomStore())
        composeRule.setContent {
            CompositionLocalProvider(LocalHouse provides model) { HelixTheme { HousePanel() } }
        }
        composeRule.waitForIdle()
        aimAt("Unlock Cellar")
        composeRule.mainClock.autoAdvance = false
    }

    private fun aimAt(button: String) {
        place = composeRule.onNodeWithContentDescription(button).fetchSemanticsNode().boundsInRoot.center
    }

    private fun press() {
        composeRule.onRoot().performTouchInput { click(place) }
        pass(48)
    }

    private fun pass(ms: Long) = composeRule.mainClock.advanceTimeBy(ms)

    private fun assertAsking(question: String = "Unlock Cellar?") {
        composeRule.onNodeWithText(question).assertExists()
        assertTrue(house.sent.isEmpty())
    }

    @Test
    fun aSecondPressAt200Ms_doesNothing_andTheQuestionStays() {
        press()
        assertAsking()
        pass(130)
        press()
        pass(100)
        assertAsking()
        composeRule.onNodeWithContentDescription("Unlock").assertIsNotEnabled()
        composeRule.onNodeWithContentDescription("Cancel").assertIsEnabled()
    }

    @Test
    fun aPressAt700Ms_opensOnce() {
        press()
        pass(652)
        composeRule.onNodeWithContentDescription("Unlock").assertIsEnabled()
        // The place of the first press is also the place of this one.
        assertTrue(
            composeRule.onNodeWithContentDescription("Unlock").fetchSemanticsNode().boundsInRoot.contains(place),
        )
        press()
        assertEquals(listOf("cellar" to HouseValue.Shut(false)), house.sent)
        composeRule.onNodeWithText("Unlock Cellar?").assertDoesNotExist()
    }

    @Test
    fun threeQuickPresses_openNothing() {
        repeat(3) {
            press()
            pass(80)
        }
        pass(2_000)
        assertAsking()
    }

    @Test
    fun aGateThatOpens_waitsToo() {
        aimAt("Open Gate")
        repeat(3) {
            press()
            pass(80)
        }
        assertAsking("Open Gate?")
    }

    @Test
    fun aMouse_waitsToo() {
        composeRule.onRoot().performMouseInput { click(place) }
        pass(150)
        composeRule.onRoot().performMouseInput { click(place) }
        pass(100)
        assertAsking()
    }

    @Test
    fun anActionWithoutAPointer_waitsToo() {
        press()
        pass(150)
        composeRule.onNodeWithContentDescription("Unlock").performSemanticsAction(SemanticsActions.OnClick)
        pass(100)
        assertAsking()
    }

    @Test
    fun cancel_worksAtOnce_andTheNextQuestionWaitsAgain() {
        press()
        composeRule.onNodeWithContentDescription("Cancel").performTouchInput { click() }
        pass(32)
        composeRule.onNodeWithText("Unlock Cellar?").assertDoesNotExist()
        pass(1_000)
        press()
        pass(100)
        press()
        pass(32)
        assertAsking()
    }
}
