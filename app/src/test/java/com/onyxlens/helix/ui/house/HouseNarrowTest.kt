package com.onyxlens.helix.ui.house

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.house.DoorKind
import com.onyxlens.helix.house.FakeHouse
import com.onyxlens.helix.house.FakeRoomStore
import com.onyxlens.helix.house.HouseRoom
import com.onyxlens.helix.house.HouseTile
import com.onyxlens.helix.house.HouseValue
import com.onyxlens.helix.house.HouseViewModel
import com.onyxlens.helix.house.LevelKind
import com.onyxlens.helix.house.RoomControl
import com.onyxlens.helix.house.SceneOption
import com.onyxlens.helix.house.failed
import com.onyxlens.helix.ui.theme.HelixTheme
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val COLUMN_DP = 245

/**
 * The column of the glasses beside a stream, with long names. Native graphics, because only they measure text with a
 * real font.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w700dp-h3000dp-mdpi")
class HouseNarrowTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val room = HouseRoom(
        "upstairs",
        "Upstairs reading corner",
        control = RoomControl.Held("the switch beside the stairs", until = "11:00 PM"),
        wholeHouse = true,
        tiles = listOf(
            HouseTile.Level("a", "Lamp beside the window", 80),
            HouseTile.Level("b", "Lamp above the table", 100, LevelKind.NEUTRAL_LAMP, note = "Follows the sun"),
            HouseTile.Level("c", "Lamp behind the couch", 40, answers = false),
            HouseTile.Level("d", "Curtain beside the stairs", 25, LevelKind.CURTAIN),
            HouseTile.Door("lock", "Greenhouse side entrance", DoorKind.LOCK, shut = true, note = "battery is low"),
            HouseTile.Door("gate", "Gate", DoorKind.DOOR, shut = false, note = "for 2 hours", warning = true),
            HouseTile.Stepper("heat", "Heating of the first floor", 21, 15..25, unit = "°", note = "Now 20°"),
            HouseTile.Scene(
                "mood",
                "Mood",
                listOf("Bright", "Calm", "Film", "Evening").map { SceneOption(it.lowercase(), it) },
            ),
            HouseTile.Page("cameras", "Cameras around the house", note = "Nothing to see"),
            HouseTile.Page("energy", "Electricity"),
            HouseTile.Status("filter", "The filter of the pump has to be changed", warning = true),
        ),
    )
    private val house = FakeHouse(listOf(room))

    private fun show(): HouseViewModel {
        val model = HouseViewModel(house, flowOf(true), FakeRoomStore())
        composeRule.setContent {
            CompositionLocalProvider(LocalHouse provides model) {
                HelixTheme { Box(Modifier.width(COLUMN_DP.dp)) { HousePanel() } }
            }
        }
        composeRule.onNodeWithText(room.name).performClick()
        composeRule.onNodeWithText("All rooms").assertExists()
        return model
    }

    private fun layoutOf(node: SemanticsNode): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        return results.single()
    }

    /** A line may only end between words, and every control is whole and inside the column. */
    private fun assertEverythingFits() {
        val isText = SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)
        val texts = composeRule.onAllNodes(isText, useUnmergedTree = true).fetchSemanticsNodes().map(::layoutOf)
        assertTrue("too few texts: ${texts.size}", texts.size > 20)
        texts.forEach { layout ->
            val text = layout.layoutInput.text.text
            for (line in 0 until layout.lineCount) {
                assertTrue("cut off: $text", !layout.isLineEllipsized(line))
                val end = layout.getLineEnd(line)
                val betweenWords = end >= text.length || text[end - 1].isWhitespace() || text[end].isWhitespace()
                assertTrue("a word is broken: $text", betweenWords)
            }
        }
        composeRule.onAllNodes(hasClickAction()).fetchSemanticsNodes().forEach { node ->
            val bounds = node.boundsInRoot
            assertTrue("outside the column: ${node.config}", bounds.right <= COLUMN_DP)
            assertTrue("too small: ${node.config}", bounds.width >= 48f && bounds.height >= 48f)
        }
    }

    @Test
    fun aRoomWithLongNames_breaksNoWord() {
        show()
        assertEverythingFits()
    }

    @Test
    fun theQuestion_takesTwoLinesAtMost_andItsButtonsAreUnderIt() {
        show()
        composeRule.onNodeWithContentDescription("Unlock Greenhouse side entrance").performClick()
        val question = composeRule.onNodeWithText("Unlock Greenhouse side entrance?").fetchSemanticsNode()
        assertTrue("lines: ${layoutOf(question).lineCount}", layoutOf(question).lineCount <= 2)
        val confirm = composeRule.onNodeWithContentDescription("Unlock").fetchSemanticsNode()
        assertTrue(confirm.boundsInRoot.top >= question.boundsInRoot.bottom)
        assertEverythingFits()
    }

    @Test
    fun retry_hasRoomOnEveryTile() {
        val model = show()
        house.refuses = true
        composeRule.runOnUiThread {
            model.lights.set("a", 10)
            model.lights.set("d", 0)
            model.commands.set("lock", HouseValue.Shut(false))
            model.commands.set("heat", HouseValue.Number(22))
            model.commands.set("mood", HouseValue.Choice("calm"))
            model.commands.set(room.id, HouseValue.Automatic)
        }
        composeRule.waitForIdle()
        assertEquals(6, model.uiState.value.failed.size)
        assertEverythingFits()
    }
}
