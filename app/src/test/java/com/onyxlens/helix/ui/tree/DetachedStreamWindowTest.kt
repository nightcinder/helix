package com.onyxlens.helix.ui.tree

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.onyxlens.helix.DetachedPanelHeader
import com.onyxlens.helix.DetachedStreamCloseGuard
import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.ui.FakeAuthManager
import com.onyxlens.helix.ui.FakeClipboardBridge
import com.onyxlens.helix.ui.FakeHomelabRepository
import com.onyxlens.helix.ui.FakeMoonlightStreamClient
import com.onyxlens.helix.ui.FakeSpatialProbe
import com.onyxlens.helix.ui.settings.SettingsField
import com.onyxlens.helix.ui.settings.SettingsPanel
import com.onyxlens.helix.ui.settings.SettingsQuestion
import com.onyxlens.helix.ui.settings.SettingsSection
import com.onyxlens.helix.ui.settings.SettingsState
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.DetachedStreamWindow
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The detached stream window's own close paths go through its Settings Leave guard. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w800dp-h900dp")
class DetachedStreamWindowTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val auth = FakeAuthManager().apply { _sessionState.value = AuthSessionState(isAuthenticated = true) }
    private val dashboard = DashboardViewModel(
        authManager = auth,
        repository = FakeHomelabRepository(),
        displayBackendDetector = DisplayBackendDetector(FakeSpatialProbe()),
    )
    private val stream = StreamViewModel(FakeMoonlightStreamClient(), FakeClipboardBridge())

    private fun show(settings: SettingsState, onFinish: () -> Unit) {
        composeRule.setContent {
            HelixTheme {
                Column {
                    DetachedPanelHeader(
                        title = "HELIX · STREAM",
                        streamState = StreamConnectionState(),
                        settings = settings,
                        onFinish = onFinish,
                    )
                    if (settings.isOpen) SettingsPanel(dashboard, stream, settings)
                }
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun detachedDock_asksWithUnsavedSettings_andStayKeepsText() {
        val settings = SettingsState().apply {
            open(SettingsSection.SERVERS)
            type(SettingsField.TERMIX, TYPED, saved = SAVED)
        }
        var finished = 0
        show(settings) { finished++ }

        composeRule.onNodeWithText("Dock it back").performClick()
        composeRule.waitForIdle()
        assertEquals(0, finished)
        assertEquals(SettingsQuestion.LEAVE, settings.question)
        composeRule.onNodeWithText("Leave without saving?").assertExists()
        composeRule.onNodeWithText("Keep editing").performClick()
        composeRule.waitForIdle()
        assertNull(settings.question)
        assertTrue(settings.isOpen)
        assertEquals(TYPED, settings.draft(SettingsField.TERMIX))
        assertEquals(0, finished)

        composeRule.onNodeWithText("Dock it back").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Leave").performClick()
        composeRule.waitForIdle()
        assertEquals(1, finished)
        assertFalse(settings.isOpen)
        assertFalse(settings.hasUnsaved)
    }

    @Test
    fun closeButton_asksWithUnsavedSettings() {
        val settings = SettingsState().apply {
            open(SettingsSection.SERVERS)
            type(SettingsField.TERMIX, TYPED, saved = SAVED)
        }
        var finished = 0
        show(settings) { finished++ }

        composeRule.onNodeWithContentDescription("Close Window").performClick()
        composeRule.waitForIdle()
        assertEquals(0, finished)
        assertEquals(SettingsQuestion.LEAVE, settings.question)
        composeRule.onNodeWithText("Leave without saving?").assertExists()
        composeRule.onNodeWithText("Leave").performClick()
        composeRule.waitForIdle()
        assertEquals(1, finished)
    }

    @Test
    fun detachedClose_withoutUnsavedSettings_finishesDirectly() {
        val settings = SettingsState().apply { open(SettingsSection.SERVERS) }
        var finished = 0
        show(settings) { finished++ }

        composeRule.onNodeWithText("Dock it back").performClick()
        composeRule.waitForIdle()
        assertEquals(1, finished)
        assertNull(settings.question)

        composeRule.onNodeWithContentDescription("Close Window").performClick()
        composeRule.waitForIdle()
        assertEquals(2, finished)
        assertNull(settings.question)
    }

    @Test
    fun closeRequest_forAnotherWindow_isIgnored() {
        val settings = SettingsState().apply { open(SettingsSection.SERVERS) }
        val windowId = DetachedStreamWindow.newWindowId()
        var finished = 0
        composeRule.setContent {
            HelixTheme {
                DetachedStreamCloseGuard(settings, windowId) { finished++ }
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle { DetachedStreamWindow.requestClose(windowId - 1) }
        composeRule.waitForIdle()
        assertEquals(0, finished)

        composeRule.runOnIdle { DetachedStreamWindow.requestClose(windowId) }
        composeRule.waitForIdle()
        assertEquals(1, finished)
    }

    @Test
    fun attach_reusesSavedWindowId_andDoesNotConsumeTheNextLaunch() {
        val first = DetachedStreamWindow.newWindowId()
        DetachedStreamWindow.expect(first)
        assertEquals(first, DetachedStreamWindow.attach())

        val second = DetachedStreamWindow.newWindowId()
        DetachedStreamWindow.expect(second)
        assertEquals(first, DetachedStreamWindow.attach(first))
        assertEquals(second, DetachedStreamWindow.attach())
    }

    private companion object {
        const val TYPED = "https://new.example.com"
        const val SAVED = "https://old.example.com"
    }
}
