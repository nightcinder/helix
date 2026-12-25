package com.onyxlens.helix.ui.snippets

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import com.onyxlens.helix.core.model.SnippetExecutionResult
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.model.TermixSnippet
import com.onyxlens.helix.ui.state.SnippetRun
import com.onyxlens.helix.ui.state.SnippetsState
import com.onyxlens.helix.ui.theme.HelixTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w660dp-h680dp")
class SnippetsScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val disk = TermixSnippet(id = 1L, name = "Disk space", command = "df -h /")
    private val errors = TermixSnippet(id = 2L, name = "Recent errors", command = "journalctl", tags = listOf("logs"))
    private var hosts by mutableStateOf(listOf(TermixHost(id = 1L, name = "core"), TermixHost(id = 2L, name = "nas")))
    private var snippets by mutableStateOf(listOf(disk, errors))
    private var run by mutableStateOf<SnippetRun>(SnippetRun.Idle)
    private val runs = mutableListOf<Pair<Long, Long>>()
    private val state = SnippetsState()
    private var first by mutableStateOf<Long?>(2L)

    private fun answered(result: SnippetExecutionResult) = SnippetRun.Answered(id = 1L, result = result)

    private fun failed(reason: String) = SnippetRun.Failed(id = 2L, snippetId = 2L, hostId = 1L, reason = reason)

    private fun show() {
        composeRule.setContent {
            HelixTheme {
                SnippetsScreen(
                    state = state,
                    snippets = snippets,
                    hosts = hosts,
                    firstHostId = first,
                    run = run,
                    onExecuteSnippet = { snippet, host -> runs += snippet to host },
                    onDismissOutput = { run = SnippetRun.Idle },
                )
            }
        }
    }

    @Test
    fun searchLooksAtNameCommandAndTags() {
        val all = listOf(disk, errors)
        assertEquals(listOf(disk), matchingSnippets(all, " DISK "))
        assertEquals(listOf(errors), matchingSnippets(all, "journal"))
        assertEquals(listOf(errors), matchingSnippets(all, "logs"))
        assertEquals(all, matchingSnippets(all, ""))
        assertEquals(emptyList<TermixSnippet>(), matchingSnippets(all, "none"))
    }

    @Test
    fun aSearchWithoutAMatch_isNotTheSameAsNoSnippets() {
        show()
        composeRule.onNodeWithText("Search snippets").performTextInput("zzz")
        composeRule.onNodeWithText("No snippet matches zzz").assertIsDisplayed()
        snippets = emptyList()
        composeRule.onNodeWithText("No snippets in Termix").assertIsDisplayed()
    }

    @Test
    fun aRunShowsItsOutput_andCanBeDismissed() {
        show()
        composeRule.onAllNodesWithText("Run")[0].performClick()
        assertEquals(listOf(1L to 2L), runs)
        run = answered(
            SnippetExecutionResult(snippetId = 1L, hostId = 2L, success = true, exitCode = 0, stdout = "42% used"),
        )
        composeRule.onNodeWithText("Disk space finished on nas").assertIsDisplayed()
        composeRule.onNodeWithText("42% used").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Dismiss snippet output").performClick()
        composeRule.onNodeWithText("Disk space finished on nas").assertDoesNotExist()
    }

    /** Every host in turn at every size a page can have, and turned from one into the other while it is chosen. */
    @Test
    fun theChosenHostIsInSight_atEverySize() {
        hosts = listOf("core", "nas", "desktop", "edge", "lab").mapIndexed { i, name -> TermixHost(i + 1L, name) }
        val sizes = listOf(
            DpSize(380.dp, 560.dp),
            DpSize(420.dp, 115.dp),
            DpSize(245.dp, 640.dp),
            DpSize(245.dp, 400.dp),
            DpSize(245.dp, 268.dp),
            DpSize(660.dp, 640.dp),
            DpSize(620.dp, 115.dp),
        )
        var size by mutableStateOf(sizes.first())
        composeRule.setContent {
            HelixTheme {
                Box(Modifier.requiredSize(size)) {
                    SnippetsScreen(
                        state = state,
                        snippets = snippets,
                        hosts = hosts,
                        firstHostId = 1L,
                        run = SnippetRun.Idle,
                        onExecuteSnippet = { _, _ -> },
                    )
                }
            }
        }
        for (host in hosts) {
            composeRule.runOnIdle { state.pick(host.id) }
            for (next in sizes) {
                size = next
                composeRule.waitForIdle()
                val chip = composeRule.onNodeWithText(host.name).assertIsSelected()
                val shown = chip.getBoundsInRoot()
                val whole = chip.getUnclippedBoundsInRoot()
                assertEquals("${host.name} at $next", whole.width.value, shown.width.value, 1f)
                assertEquals("${host.name} at $next", whole.height.value, shown.height.value, 1f)
                val search = composeRule.onNodeWithText("Search snippets").getUnclippedBoundsInRoot()
                assertTrue("the search at $next is ${search.width}", search.width >= 150.dp)
            }
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h300dp")
    fun onALowPage_theResultComesInOnTopOfTheList() {
        show()
        run = answered(SnippetExecutionResult(snippetId = 1L, hostId = 2L, success = true, stdout = "42% used"))
        val result = composeRule.onNodeWithText("Disk space finished on nas").assertIsDisplayed()
        val row = composeRule.onNodeWithText("Disk space").getUnclippedBoundsInRoot()
        assertTrue(result.getUnclippedBoundsInRoot().bottom < row.top)
    }

    @Test
    @Config(qualifiers = "w300dp-h480dp")
    fun manyHostsAndALongAnswer_leaveRoomForTheSnippets() {
        hosts = (1L..40L).map { TermixHost(id = it, name = "host-$it") }
        first = 30L
        show()
        composeRule.onNodeWithText("host-30").assertIsDisplayed()
        composeRule.onNodeWithText("Disk space").assertIsDisplayed()

        val long = (1..100).joinToString("\n") { "line $it" }
        run = answered(SnippetExecutionResult(snippetId = 1L, hostId = 30L, success = true, stdout = long))
        composeRule.onNodeWithText("Disk space finished on host-30").assertIsDisplayed()
        composeRule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Recent errors"))
        composeRule.onNodeWithText("Recent errors").assertIsDisplayed()
    }

    @Test
    fun closedWhileItIsOpen_itBeginsWithAHostOfTheNewServer() {
        show()
        composeRule.onNodeWithText("core").performClick()
        composeRule.runOnIdle {
            hosts = listOf(TermixHost(id = 1L, name = "elsewhere"), TermixHost(id = 9L, name = "new"))
            first = 9L
            state.reset()
        }
        composeRule.waitForIdle()
        assertEquals(9L, state.hostId)
    }

    @Test
    fun aRunThatFails_showsTheReason_andNotTheOutputOfTheOneBefore() {
        run = answered(SnippetExecutionResult(snippetId = 1L, success = true, stdout = "42% used"))
        show()
        composeRule.onAllNodesWithText("Run")[1].performClick()
        run = failed("Snippet execution failed: timeout")
        composeRule.onNodeWithText("Snippet execution failed: timeout").assertIsDisplayed()
        composeRule.onNodeWithText("42% used").assertDoesNotExist()
    }

    @Test
    fun aHostThatIsGone_isNotReplaced_andRunAsks() {
        show()
        composeRule.onNodeWithText("nas").assertIsSelected()
        first = 1L
        composeRule.onNodeWithText("nas").assertIsSelected()

        hosts = listOf(TermixHost(id = 1L, name = "core"), TermixHost(id = 3L, name = "lab"))
        composeRule.onNodeWithText("core").assertIsNotSelected()
        composeRule.onNodeWithText("lab").assertIsNotSelected()
        composeRule.onAllNodesWithText("Run")[0].performClick()
        composeRule.onNodeWithText("Choose a host for Disk space").assertIsDisplayed()
        assertTrue("nothing ran", runs.isEmpty())

        composeRule.onNodeWithText("lab").performClick()
        composeRule.onNodeWithText("Choose a host for Disk space").assertDoesNotExist()
        assertTrue("a choice is not a run", runs.isEmpty())
        composeRule.onAllNodesWithText("Run")[0].performClick()
        assertEquals(listOf(1L to 3L), runs)
    }

    @Test
    fun aHostListThatComesAgain_leavesTheChoice() {
        show()
        composeRule.onNodeWithText("nas").assertIsSelected()
        val all = hosts
        hosts = emptyList()
        composeRule.onNodeWithText("No hosts to run on").assertIsDisplayed()
        first = 1L
        hosts = all.reversed()
        composeRule.onNodeWithText("nas").assertIsSelected()
    }

    @Test
    fun runWaits_whileOneRuns_andWithoutAnyHosts() {
        show()
        run = SnippetRun.Running(id = 2L, snippetId = 2L, hostId = 1L)
        composeRule.onAllNodesWithText("Run").assertCountEquals(2)[0].assertIsNotEnabled()
        run = SnippetRun.Idle
        hosts = emptyList()
        composeRule.onNodeWithText("No hosts to run on").assertIsDisplayed()
        composeRule.onAllNodesWithText("Run")[0].assertIsNotEnabled()
    }

    @Test
    fun theTitleSaysHowItEnded_andNoCodeWhenThereIsNone() {
        val failed = SnippetExecutionResult(success = false)
        assertEquals("Disk space failed", snippetResultTitle(failed, "Disk space", null))
        assertEquals("Snippet failed on nas, exit code 2", snippetResultTitle(failed.copy(exitCode = 2), null, "nas"))
        val worked = failed.copy(success = true, exitCode = 0)
        assertEquals("Disk space finished on nas", snippetResultTitle(worked, "Disk space", "nas"))
    }
}
