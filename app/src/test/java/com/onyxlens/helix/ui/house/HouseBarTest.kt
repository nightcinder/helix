package com.onyxlens.helix.ui.house

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import com.onyxlens.helix.house.FakeHouse
import com.onyxlens.helix.house.FakeRoomStore
import com.onyxlens.helix.house.HouseRoom
import com.onyxlens.helix.house.HouseValue
import com.onyxlens.helix.house.HouseViewModel
import com.onyxlens.helix.house.LevelKind
import com.onyxlens.helix.house.lamp
import com.onyxlens.helix.ui.theme.HelixTheme
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The four things that are drawn as a bar: only a click sets one, never a drag. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w700dp-h1600dp-mdpi")
class HouseBarTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val bars = listOf("Ceiling", "Blind", "Fan", "All lights")
    private val house = FakeHouse(
        listOf(
            HouseRoom(
                "studio",
                "Studio",
                listOf(
                    lamp("ceiling", 80),
                    lamp("shelf", 40),
                    lamp("fan", 100).copy(dimmable = false),
                    lamp("blind", 25, LevelKind.CURTAIN),
                ),
            ),
        ),
    )

    @Before
    fun show() {
        val model = HouseViewModel(house, flowOf(true), FakeRoomStore())
        composeRule.setContent {
            CompositionLocalProvider(LocalHouse provides model) { HelixTheme { HousePanel() } }
        }
        composeRule.waitForIdle()
    }

    private fun assertNothingSent(what: String) {
        composeRule.waitForIdle()
        assertEquals(what, emptyList<Pair<String, HouseValue>>(), house.sent)
    }

    /** Places on a bar, as parts of its width and height. Each path starts and ends on the bar. */
    private val paths = mapOf(
        "to the right" to listOf(Offset(0.2f, 0.5f), Offset(0.5f, 0.5f), Offset(0.8f, 0.5f)),
        "to the left" to listOf(Offset(0.8f, 0.5f), Offset(0.3f, 0.5f)),
        "down" to listOf(Offset(0.5f, 0.1f), Offset(0.5f, 0.5f), Offset(0.5f, 0.9f)),
        "up" to listOf(Offset(0.5f, 0.9f), Offset(0.5f, 0.1f)),
        "aslant" to listOf(Offset(0.4f, 0.2f), Offset(0.6f, 0.8f)),
        "there and back" to listOf(Offset(0.4f, 0.5f), Offset(0.6f, 0.5f), Offset(0.4f, 0.5f)),
    )

    @Test
    fun aDragWithAFinger_setsNothing() {
        for (bar in bars) for ((name, path) in paths) {
            composeRule.onNodeWithContentDescription(bar).performTouchInput {
                fun at(place: Offset) = Offset(width * place.x, height * place.y)
                down(at(path.first()))
                path.drop(1).forEach { moveTo(at(it)) }
                up()
            }
            assertNothingSent("$bar, $name")
        }
    }

    @Test
    fun aDragWithTheMouse_setsNothing() {
        for (bar in bars) for ((name, path) in paths) {
            composeRule.onNodeWithContentDescription(bar).performMouseInput {
                fun at(place: Offset) = Offset(width * place.x, height * place.y)
                moveTo(at(path.first()))
                press()
                path.drop(1).forEach { moveTo(at(it)) }
                release()
            }
            assertNothingSent("$bar, $name")
        }
    }

    @Test
    fun aDragOnTheIcon_isNoClickEither() {
        composeRule.onNodeWithContentDescription("Turn off Ceiling").performTouchInput {
            down(Offset(width * 0.2f, height * 0.5f))
            moveTo(Offset(width * 0.8f, height * 0.5f))
            up()
        }
        assertNothingSent("the icon")
    }

    @Test
    fun aClickAfterADrag_works_alsoWhenTheFingerIsNotQuiteStill() {
        val expected = mapOf(
            "Ceiling" to listOf("ceiling" to HouseValue.Level(50)),
            "Blind" to listOf("blind" to HouseValue.Level(50)),
            "Fan" to listOf("fan" to HouseValue.Level(0)),
        )
        expected.forEach { (bar, sent) ->
            house.sent.clear()
            composeRule.onNodeWithContentDescription(bar).performTouchInput {
                down(centerLeft)
                moveTo(centerRight - Offset(1f, 0f))
                up()
            }
            assertNothingSent(bar)
            composeRule.onNodeWithContentDescription(bar).performTouchInput {
                down(center)
                moveBy(Offset(2f, 1f))
                up()
            }
            composeRule.waitForIdle()
            assertEquals(bar, sent, house.sent)
        }
    }

    @Test
    fun aScreenReader_setsALevelAfterADrag() {
        val ceiling = composeRule.onNodeWithContentDescription("Ceiling")
        ceiling.performTouchInput {
            down(centerLeft)
            moveTo(center)
            up()
        }
        ceiling.performSemanticsAction(SemanticsActions.SetProgress) { it(0.3f) }
        composeRule.waitForIdle()
        assertEquals(listOf("ceiling" to HouseValue.Level(30)), house.sent)
    }

    @Test
    fun theBarForAll_saysOnWhileOnlyTheLampThatCannotDimIsOn_andTurnsItOff() {
        composeRule.runOnUiThread {
            house.reports("ceiling", 0)
            house.reports("shelf", 0)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Turn off all lights").performTouchInput { click() }
        composeRule.waitForIdle()
        assertEquals(listOf("fan" to HouseValue.Level(0)), house.sent)
        composeRule.onNodeWithContentDescription("Turn on all lights").assertExists()
        composeRule.onNodeWithText("On").assertDoesNotExist()
    }
}
