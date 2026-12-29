package com.onyxlens.helix.ui.tree

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.onyxlens.helix.core.model.DockerContainer
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.model.TermixSnippet
import com.onyxlens.helix.ui.parts.HelixMenuHost
import com.onyxlens.helix.ui.theme.HelixTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The menu and the question of a row are drawn in the window, not in one of their own. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w320dp-h800dp")
class TreeQuestionTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val done = mutableListOf<NodeAction>()
    private val snippetsRun = mutableListOf<Pair<Long, Long>>()

    private fun show(node: TreeNode) = composeRule.setContent {
        HelixTheme {
            HelixMenuHost {
                TreePane(
                    rows = listOf(TreeRow(node, depth = 0, expandable = false, expanded = false)),
                    loadingHosts = emptySet(),
                    snippets = listOf(TermixSnippet(id = 7L, name = "uptime")),
                    highlightKeys = emptySet(),
                    onTap = {},
                    onAction = { _, action -> done += action },
                    onRunSnippet = { host, snippet -> snippetsRun += host to snippet },
                )
            }
        }
    }

    private val container = TreeNode.Container(1L, "core", DockerContainer(id = "c1", name = "loki", state = "running"))

    @Test
    fun stopping_asksOnce_underTheRow() {
        show(container)
        composeRule.onNodeWithContentDescription("Actions for loki").performClick()
        composeRule.onNodeWithText("Stop").performClick()
        assertTrue("nothing yet", done.isEmpty())
        composeRule.onNodeWithText("Stop container \"loki\"?").assertExists()
        composeRule.onNode(isRoot()).assertExists()

        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.onNodeWithText("Cancel").assertDoesNotExist()
        assertTrue(done.isEmpty())

        composeRule.onNodeWithContentDescription("Actions for loki").performClick()
        composeRule.onNodeWithText("Stop").performClick()
        composeRule.onNodeWithText("Stop").performClick()
        assertEquals(listOf(NodeAction.STOP), done)
        composeRule.onNodeWithText("Cancel").assertDoesNotExist()
    }

    @Test
    fun theMenu_runsWhatItSays() {
        show(TreeNode.Host(TermixHost(id = 1L, name = "core", ip = "192.0.2.10"), HostStatus.ONLINE))
        composeRule.onNodeWithContentDescription("Actions for core").performClick()
        composeRule.onNode(isRoot()).assertExists()
        composeRule.onNodeWithText("Refresh").performClick()
        assertEquals(listOf(NodeAction.REFRESH), done)

        composeRule.onNodeWithContentDescription("Actions for core").performClick()
        composeRule.onNodeWithText("Snippets").performClick()
        composeRule.onNodeWithText("uptime").performClick()
        assertEquals(listOf(1L to 7L), snippetsRun)
        composeRule.onNodeWithText("uptime").assertDoesNotExist()
    }
}
