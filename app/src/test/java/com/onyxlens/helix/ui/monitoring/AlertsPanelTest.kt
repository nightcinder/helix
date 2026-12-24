package com.onyxlens.helix.ui.monitoring

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.onyxlens.helix.core.model.AlertSource
import com.onyxlens.helix.core.model.MonitoringSnapshot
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
class AlertsPanelTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun aSourceThatIsNotSetUp_isNoAllClear() {
        val all = AlertSource.entries.toSet()
        assertEquals(true, isNotSetUp(null, all))
        assertEquals(true, isNotSetUp(null, all - AlertSource.DIUN))
        assertEquals(false, isNotSetUp(null, all - AlertSource.GRAFANA))
        assertEquals(true, isNotSetUp(AlertSource.UPTIME_KUMA, setOf(AlertSource.UPTIME_KUMA)))
        assertEquals(false, isNotSetUp(AlertSource.GRAFANA, setOf(AlertSource.UPTIME_KUMA)))
    }

    @Test
    fun withNothingSetUp_thePanelSaysSo() {
        val snapshot = MonitoringSnapshot(sourcesNotSetUp = AlertSource.entries.toSet(), lastUpdatedEpochMs = 1L)
        composeRule.setContent {
            HelixTheme {
                AlertsFeedPanel(MonitoringUiState(snapshot = snapshot), emptyList(), {}, {}, {})
            }
        }
        composeRule.onNodeWithText("No alert source is set up.").assertIsDisplayed()
        composeRule.onNodeWithText("No firing alerts or pending image updates.").assertDoesNotExist()
    }
}
