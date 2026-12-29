package com.onyxlens.helix.ui.tree

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.onyxlens.helix.ui.theme.HelixTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** House in Tree: one row at the root and one tab. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h800dp")
class TreeHouseTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theRow_opensHouse_alsoWhileThereAreNoHosts() {
        var opened = 0
        show(filter = "") { opened++ }
        composeRule.onNodeWithText("No hosts yet. Check the Termix session.").assertExists()
        composeRule.onNodeWithText("House").performClick()
        assertEquals(1, opened)
    }

    @Test
    fun withoutHouse_thereIsNoRow() {
        show(filter = "", onOpenHouse = null)
        composeRule.onNodeWithText("House").assertDoesNotExist()
    }

    @Test
    fun theFilter_appliesToTheRowToo() {
        assertTrue(rowMatches(HOUSE_LABEL, " hou"))
        assertFalse(rowMatches(HOUSE_LABEL, "nas"))
        show(filter = "nas") {}
        composeRule.onNodeWithText("House").assertDoesNotExist()
    }

    @Test
    fun theTab_existsOnce() {
        val tab = contentTab(TabKind.HOUSE)
        val tabs = TabsState().open(tab).open(contentTab(TabKind.ALERTS)).open(tab)
        assertEquals("House", tab.title)
        assertEquals(2, tabs.tabs.size)
        assertEquals(TabKind.HOUSE, tabs.active?.kind)
    }

    @Test
    fun theFilterMatchesARoom_andAutoExpandsTheHouseRow() {
        val rooms = listOf(TreeHouseRoom("living", "Living room", "Lights off"))
        show(filter = "living", summary = "Lights off", rooms = rooms) {}
        composeRule.onNodeWithText("Living room").assertExists()
    }

    @Test
    fun theRow_saysWhatTheHouseSays() {
        show(filter = "", summary = "2 lights on") {}
        composeRule.onNodeWithText("2 lights on").assertExists()
    }

    private fun show(
        filter: String,
        summary: String? = null,
        rooms: List<TreeHouseRoom> = emptyList(),
        onOpenHouse: (() -> Unit)?,
    ) {
        composeRule.setContent {
            HelixTheme {
                TreePane(
                    rows = emptyList(),
                    loadingHosts = emptySet(),
                    snippets = emptyList(),
                    highlightKeys = emptySet(),
                    onTap = {},
                    onAction = { _, _ -> },
                    onRunSnippet = { _, _ -> },
                    filter = filter,
                    houseSummary = summary,
                    onOpenHouse = onOpenHouse,
                    houseRooms = rooms,
                )
            }
        }
    }
}
