package com.onyxlens.helix.ui.workspace

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.onyxlens.helix.core.model.AlertSeverity
import com.onyxlens.helix.core.model.AlertSource
import com.onyxlens.helix.core.model.MonitoringAlert
import com.onyxlens.helix.core.model.MonitoringSnapshot
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.ui.state.MonitoringUiState
import com.onyxlens.helix.ui.theme.HelixTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w900dp-h1200dp")
class AlertListTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val core = TermixHost(id = 1L, name = "core", enableTerminal = true)
    private val safe = TermixHost(id = 2L, name = "safe", enableTerminal = false)
    private var hosts by mutableStateOf(listOf(core, safe))
    private var state by mutableStateOf(MonitoringUiState())
    private var checks = 0
    private var presses = 0
    private val terminals = mutableListOf<Long>()

    private fun alert(id: String, host: String, source: AlertSource = AlertSource.GRAFANA) = MonitoringAlert(
        id = id,
        source = source,
        severity = AlertSeverity.WARNING,
        title = "Alert $id",
        summary = "registry.example.com/image-$id:1",
        targetHostName = host,
    )

    private fun loaded(vararg alerts: MonitoringAlert, errors: Map<AlertSource, String> = emptyMap()) =
        MonitoringUiState(MonitoringSnapshot(alerts.toList(), sourceErrors = errors, lastUpdatedEpochMs = 1L))

    private fun show() {
        composeRule.setContent {
            HelixTheme {
                AlertList(
                    state = state,
                    hosts = hosts,
                    onCheck = { checks++ },
                    onTryAgain = { presses++ },
                    action = { _, host -> terminalAction(host) { terminals += it.id } },
                )
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun beforeTheFirstAnswer_itDoesNotSayThatAllIsWell() {
        show()
        composeRule.onNodeWithContentDescription("Loading").assertIsDisplayed()
        composeRule.onAllNodesWithText("Nothing is wrong.").assertCountEquals(0)
        assertEquals("checks on opening", 1, checks)

        state = loaded()
        composeRule.onNodeWithText("Nothing is wrong.").assertIsDisplayed()
    }

    @Test
    fun terminal_opensOnTheHostOfThatAlert_andOnlyWhereThereIsOne() {
        state = loaded(alert("a", "core"), alert("b", "safe"), alert("c", "host unknown"))
        show()
        composeRule.onAllNodesWithText("Terminal").assertCountEquals(1)
        composeRule.onNodeWithContentDescription("Terminal, Alert a").performClick()
        assertEquals(listOf(1L), terminals)
    }

    @Test
    fun aSilentSource_saysWhyOnce_andCanBeAskedAgain() {
        val offLan = "Prometheus access denied"
        state = loaded(errors = mapOf(AlertSource.PROMETHEUS to offLan, AlertSource.UPTIME_KUMA to offLan))
        show()
        composeRule.onNodeWithText("Uptime Kuma and Prometheus did not answer. The other two did.").assertIsDisplayed()
        composeRule.onAllNodesWithText(offLan).assertCountEquals(1)
        val before = checks
        composeRule.onNodeWithText("Try again").performClick()
        assertEquals(before + 1, checks)
        assertEquals("a check by itself is no press", 1, presses)

        state = state.copy(isLoading = true)
        composeRule.onNodeWithText("Try again").assertIsNotEnabled()
        state = state.copy(isLoading = false)
        composeRule.onNodeWithText("Try again").assertIsEnabled()
        // The next check runs by itself.
        state = state.copy(isLoading = true)
        composeRule.onNodeWithText("Try again").assertIsEnabled()
    }

    @Test
    fun itChecksAgainByItself_butNotOnTopOfARunningCheck() {
        state = loaded()
        show()
        assertEquals(1, checks)
        composeRule.mainClock.advanceTimeBy(HALF_A_MINUTE)
        composeRule.waitForIdle()
        assertEquals(2, checks)

        state = state.copy(isLoading = true)
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(HALF_A_MINUTE)
        composeRule.waitForIdle()
        assertEquals(2, checks)
    }

    @Test
    fun withoutHosts_thereIsAWayToAsk() {
        hosts = emptyList()
        show()
        assertEquals("nothing to check with", 0, checks)
        composeRule.onNodeWithText("Try again").performClick()
        assertEquals(1, checks)
    }

    @Test
    fun withoutHosts_aResultStaysFresh() {
        hosts = emptyList()
        state = loaded()
        show()
        assertEquals(1, checks)
        composeRule.mainClock.advanceTimeBy(HALF_A_MINUTE)
        composeRule.waitForIdle()
        assertEquals(2, checks)
    }

    @Test
    fun tryAgain_duringACheck_waitsForThatOne() {
        state = loaded(errors = mapOf(AlertSource.GRAFANA to "HTTP 503")).copy(isLoading = true)
        show()
        composeRule.onNodeWithText("Try again").performClick()
        composeRule.onNodeWithText("Try again").assertIsNotEnabled()
        assertEquals(0, checks)
        assertEquals("for the next check", 1, presses)
    }

    @Test
    fun theColourOfARow_isSpokenToo() {
        state = loaded(alert("a", "core"), alert("b", "core").copy(severity = AlertSeverity.CRITICAL))
        show()
        composeRule.onNode(hasText("Alert a") and hasStateDescription("Warning")).assertIsDisplayed()
        composeRule.onNode(hasText("Alert b") and hasStateDescription("Critical")).assertIsDisplayed()
    }

    @Test
    fun review_opensAndClosesTheImages() {
        state = loaded(alert("x", "host unknown", AlertSource.DIUN), alert("y", "host unknown", AlertSource.DIUN))
        show()
        composeRule.onNodeWithText("Nothing is wrong.").assertIsDisplayed()
        composeRule.onNodeWithText("2 newer images").assertIsDisplayed()
        composeRule.onNodeWithText("image-x:1, image-y:1").assertIsDisplayed()

        composeRule.onNodeWithText("Review").performClick()
        composeRule.onNode(hasText("registry.example.com/image-y:1")).assertIsDisplayed()
        composeRule.onNodeWithText("Close").performClick()
        composeRule.onAllNodesWithText("registry.example.com/image-y:1").assertCountEquals(0)
    }

    private companion object {
        const val HALF_A_MINUTE = 30_100L
    }
}
