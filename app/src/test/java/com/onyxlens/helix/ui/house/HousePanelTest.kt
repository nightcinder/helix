package com.onyxlens.helix.ui.house

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import com.onyxlens.helix.house.DoorKind
import com.onyxlens.helix.house.FakeHouse
import com.onyxlens.helix.house.FakeRoomStore
import com.onyxlens.helix.house.HouseRoom
import com.onyxlens.helix.house.HouseState
import com.onyxlens.helix.house.HouseTile
import com.onyxlens.helix.house.HouseValue
import com.onyxlens.helix.house.HouseViewModel
import com.onyxlens.helix.house.RoomControl
import com.onyxlens.helix.house.SceneOption
import com.onyxlens.helix.house.lamp
import com.onyxlens.helix.ui.theme.HelixTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The window next to a rail: what is on screen and what a click does. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w700dp-h1600dp")
class HousePanelTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val whole = HouseRoom(
        "whole",
        "Whole house",
        listOf(
            HouseTile.Door("gate", "Gate", DoorKind.DOOR, shut = true),
            HouseTile.Page("cameras", "Cameras", cameras = listOf("North", "South", "Yard")),
            HouseTile.Page("oven", "Oven"),
            HouseTile.Status("water", "Water is on"),
        ),
        wholeHouse = true,
    )
    private val studio = HouseRoom(
        "studio",
        "Studio",
        listOf(
            lamp("ceiling", 80),
            lamp("shelf", 40),
            HouseTile.Stepper("heat", "Heating", 20, 15..25, unit = "°"),
            HouseTile.Scene("mood", "Mood", listOf(SceneOption("calm", "Calm"), SceneOption("work", "Work")), "calm"),
        ),
        control = RoomControl.Automatic,
    )
    private val hall = HouseRoom("hall", "Hall", listOf(lamp("spot", 0)))
    private val house = FakeHouse(listOf(whole, studio, hall))
    private var visible by mutableStateOf(true)

    private fun show(room: String = "studio"): HouseViewModel {
        val model = HouseViewModel(house, flowOf(true), FakeRoomStore(room))
        composeRule.setContent {
            CompositionLocalProvider(LocalHouse provides model) {
                HelixTheme { if (visible) HousePanel() }
            }
        }
        composeRule.waitForIdle()
        return model
    }

    @Test
    fun aClickOnTheBar_setsTheLevelAtThatPlace() {
        show()
        composeRule.onNodeWithContentDescription("Ceiling").performTouchInput {
            click(Offset(width * 0.25f, height / 2f))
        }
        composeRule.waitForIdle()
        assertEquals(listOf("ceiling" to HouseValue.Level(25)), house.sent)
        composeRule.onNodeWithText("25%").assertExists()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun theWheelOverABar_changesNothing() {
        show()
        composeRule.onNodeWithContentDescription("Ceiling").performMouseInput {
            moveTo(center)
            scroll(100f)
        }
        composeRule.waitForIdle()
        assertTrue(house.sent.isEmpty())
    }

    @Test
    fun allLights_movesBothLamps_andIsNotThereForOneLamp() {
        show()
        composeRule.onNodeWithContentDescription("Turn off all lights").performClick()
        composeRule.waitForIdle()
        assertEquals(setOf("ceiling", "shelf"), house.sent.map { it.first }.toSet())

        composeRule.onNodeWithText("Hall").performClick()
        composeRule.onNodeWithContentDescription("Spot").assertExists()
        composeRule.onNodeWithText("All lights").assertDoesNotExist()
    }

    @Test
    fun aLampThatDoesNotFollow_saysSo_andRetryAsksAgain() {
        show()
        house.refuses = true
        composeRule.onNodeWithContentDescription("Turn off Shelf").performClick()
        composeRule.onNodeWithText("Didn't change").assertExists()
        composeRule.onNodeWithText("40%").assertExists()
        house.refuses = false
        composeRule.onNodeWithContentDescription("Retry, Shelf").performClick()
        composeRule.onNodeWithText("Didn't change").assertDoesNotExist()
        assertEquals(listOf("shelf" to HouseValue.Level(0)), house.sent)
    }

    @Test
    fun whatFailedWhileTheRoomWasClosed_isToldThere_andNowhereElse() {
        show()
        house.gate = CompletableDeferred()
        composeRule.onNodeWithContentDescription("Turn off Shelf").performClick()
        composeRule.onNodeWithText("Hall").performClick()
        house.refuses = true
        composeRule.runOnUiThread { house.gate?.complete(Unit) }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Didn't change").assertDoesNotExist()
        composeRule.onNodeWithText("Studio").performClick()
        composeRule.onNodeWithText("Didn't change").assertExists()
        composeRule.onNodeWithContentDescription("Retry, Shelf").assertExists()
    }

    @Test
    fun aLampThatDoesNotAnswer_isNoControl() {
        house.state.value = HouseState.Live(
            listOf(HouseRoom("studio", "Studio", listOf(lamp("ceiling", 80).copy(answers = false)))),
        )
        show()
        composeRule.onNodeWithText("No response").assertExists()
        composeRule.onNodeWithContentDescription("Ceiling").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Turn off Ceiling").assertDoesNotExist()
    }

    @Test
    fun openingTheGate_asksInTheTile_withoutAWindow() {
        show(room = "whole")
        composeRule.onNodeWithContentDescription("Open Gate").performClick()
        composeRule.onNodeWithText("Open Gate?").assertExists()
        composeRule.onNode(isRoot()).assertExists()
        assertTrue(house.sent.isEmpty())
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.onNodeWithText("Open Gate?").assertDoesNotExist()

        composeRule.onNodeWithContentDescription("Open Gate").performClick()
        composeRule.mainClock.advanceTimeBy(ASK_SETTLE_MS + 100)
        composeRule.onNodeWithText("Open").performClick()
        assertEquals(listOf("gate" to HouseValue.Shut(false)), house.sent)
        // Asked for, not there yet.
        composeRule.onNodeWithText("Opening").assertExists()
    }

    @Test
    fun theQuestion_isGoneAfterAVisitToAnotherRoom_orAnotherWindow() {
        show(room = "whole")
        composeRule.onNodeWithContentDescription("Open Gate").performClick()
        composeRule.onNodeWithText("Hall").performClick()
        composeRule.onNodeWithText("Whole house").performClick()
        composeRule.onNodeWithText("Open Gate?").assertDoesNotExist()

        composeRule.onNodeWithContentDescription("Open Gate").performClick()
        visible = false
        composeRule.waitForIdle()
        visible = true
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Open Gate?").assertDoesNotExist()
        assertTrue(house.sent.isEmpty())
    }

    @Test
    fun whileTheHouseIsGone_noOldValueIsOnScreen() {
        val model = show()
        composeRule.onNodeWithText("40%").assertExists()
        model.commands.pressDoor("gate")
        house.state.value = HouseState.Unreachable()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Can't reach the house").assertExists()
        composeRule.onNodeWithText("40%").assertDoesNotExist()
        composeRule.onNodeWithText("Studio").assertDoesNotExist()
        composeRule.onNodeWithText("Retry").performClick()
        assertEquals(1, house.reconnects)
    }

    @Test
    fun aPage_opensInTheWindow_andBackLeadsToTheRoom() {
        show(room = "whole")
        composeRule.onNodeWithText("Oven").performClick()
        composeRule.onNodeWithText("This page is not connected yet").assertExists()
        composeRule.onNode(isRoot()).assertExists()
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.onNodeWithText("This page is not connected yet").assertDoesNotExist()

        composeRule.onNodeWithText("Cameras").performClick()
        listOf("North", "South", "Yard").forEach { composeRule.onNodeWithText(it).assertExists() }
    }

    @Test
    fun aStatus_isTextOnly() {
        show(room = "whole")
        composeRule.onNodeWithText("Water is on").assertExists()
        composeRule.onNode(hasText("Water is on") and hasClickAction()).assertDoesNotExist()
    }

    @Test
    fun steppersAndScenes_askTheHouse() {
        show()
        composeRule.onNodeWithContentDescription("Heating up").performScrollTo().performClick()
        composeRule.onNodeWithText("21°").assertExists()
        composeRule.onNodeWithText("Work").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("heat" to HouseValue.Number(21), "mood" to HouseValue.Choice("work")), house.sent)
    }

    @Test
    fun resumeNow_isThereOnlyWhenTheHouseSaysThatTheRoomIsHeld() {
        show()
        composeRule.onNodeWithText("Automatic").assertExists()
        composeRule.onNodeWithText("Resume now").assertDoesNotExist()

        val held = studio.copy(control = RoomControl.Held("the wall switch", "9:00 PM"))
        house.state.value = HouseState.Live(listOf(whole, held, hall))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Set by the wall switch until 9:00 PM").assertExists()
        composeRule.onNodeWithText("Resume now").performClick()
        assertEquals(listOf("studio" to HouseValue.Automatic), house.sent)

        composeRule.onNodeWithText("Hall").performClick()
        composeRule.onNodeWithText("Automatic").assertDoesNotExist()
    }
}

/** All rooms side by side, as in Home Space. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1400dp-h900dp")
class HouseEveryRoomTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun everyRoomIsThereAtOnce_andWorks() {
        val house = FakeHouse(
            listOf(
                HouseRoom("studio", "Studio", listOf(lamp("ceiling", 80))),
                HouseRoom("hall", "Hall", listOf(lamp("spot", 0))),
            ),
        )
        val model = HouseViewModel(house, flowOf(true), FakeRoomStore())
        composeRule.setContent {
            CompositionLocalProvider(LocalHouse provides model) {
                HelixTheme { HousePanel(everyRoom = true) }
            }
        }
        composeRule.onNodeWithContentDescription("Ceiling").assertExists()
        composeRule.onNodeWithContentDescription("Turn on Spot").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("spot" to HouseValue.Level(50)), house.sent)
    }
}

/** On a phone: the list of rooms, then the room. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h800dp")
class HousePhoneTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun aRoom_opensFromTheList_andLeadsBackToIt() {
        val house = FakeHouse(
            listOf(
                HouseRoom("studio", "Studio", listOf(lamp("ceiling", 80))),
                HouseRoom("hall", "Hall", listOf(lamp("spot", 0))),
            ),
        )
        val model = HouseViewModel(house, flowOf(true), FakeRoomStore())
        composeRule.setContent {
            CompositionLocalProvider(LocalHouse provides model) { HelixTheme { HousePanel() } }
        }
        composeRule.onNodeWithText("House").assertExists()
        composeRule.onNodeWithText("Ceiling 80%").assertExists()
        composeRule.onNodeWithContentDescription("Spot").assertDoesNotExist()
        // Nothing is open, so nothing is marked.
        composeRule.onAllNodes(isSelected()).assertCountEquals(0)
        composeRule.onNodeWithText("Hall").performClick()
        composeRule.onNodeWithContentDescription("Spot").assertExists()
        composeRule.onNodeWithText("Studio").assertDoesNotExist()
        composeRule.onNodeWithText("All rooms").performClick()
        composeRule.onNodeWithText("Studio").assertExists()
        composeRule.onAllNodes(isSelected()).assertCountEquals(0)
    }
}
