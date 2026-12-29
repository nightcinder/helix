package com.onyxlens.helix.ui.tree

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.onyxlens.helix.DetachedStreamCloseGuard
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.ui.FakeWorkspaceTreeRepository
import com.onyxlens.helix.ui.settings.SettingsField
import com.onyxlens.helix.ui.settings.SettingsQuestion
import com.onyxlens.helix.ui.settings.SettingsSection
import com.onyxlens.helix.ui.settings.SettingsState
import com.onyxlens.helix.ui.state.DetachedStreamWindow
import com.onyxlens.helix.ui.state.StreamSurface
import com.onyxlens.helix.ui.state.TreeViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Switching Home Space <-> Full Space docks the one stream surface back into its tab. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1200dp-h900dp")
class StreamSpaceSyncTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val desktop = TermixHost(id = 20L, name = "desktop", ip = "192.0.2.20")
    private val tree = TreeViewModel(FakeWorkspaceTreeRepository())
    private val tab = desktop.streamTab()

    @Test
    fun homeToFullSpace_docksDetachedStreamIntoItsTab() {
        tree.openTab(tab)
        val windowId = DetachedStreamWindow.newWindowId()
        tree.detachStream(windowId, tab.id)
        var fullSpace by mutableStateOf(false)
        val settings = SettingsState()
        var finished = false
        composeRule.setContent {
            HelixTheme {
                StreamSpaceSync(fullSpace, tree)
                DetachedStreamCloseGuard(settings, windowId) {
                    finished = true
                    DetachedStreamWindow.closed(windowId)
                }
            }
        }
        composeRule.waitForIdle()
        assertTrue(tree.uiState.value.streamDetached)

        composeRule.runOnIdle { fullSpace = true }
        composeRule.waitForIdle()
        assertTrue(finished)
        assertFalse(tree.uiState.value.streamDetached)
        assertEquals(StreamSurface.InTab, tree.uiState.value.streamSurface)
    }

    @Test
    fun homeToFullSpace_withUnsavedSettings_asksFirst_andKeepsDetachedOnStay() {
        tree.openTab(tab)
        val windowId = DetachedStreamWindow.newWindowId()
        tree.detachStream(windowId, tab.id)
        val settings = SettingsState().apply {
            open(SettingsSection.SERVERS)
            type(SettingsField.TERMIX, TYPED, saved = SAVED)
        }
        var fullSpace by mutableStateOf(false)
        var finished = false
        composeRule.setContent {
            HelixTheme {
                StreamSpaceSync(fullSpace, tree)
                DetachedStreamCloseGuard(settings, windowId) {
                    finished = true
                    DetachedStreamWindow.closed(windowId)
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle { fullSpace = true }
        composeRule.waitForIdle()
        assertEquals(SettingsQuestion.LEAVE, settings.question)
        assertFalse(finished)
        assertTrue(tree.uiState.value.streamDetached)

        composeRule.runOnIdle { settings.stay() }
        composeRule.waitForIdle()
        assertTrue(tree.uiState.value.streamDetached)

        DetachedStreamWindow.requestClose(windowId)
        composeRule.waitForIdle()
        assertEquals(SettingsQuestion.LEAVE, settings.question)
        composeRule.runOnIdle { settings.agree() }
        composeRule.waitForIdle()
        assertTrue(finished)
        assertFalse(tree.uiState.value.streamDetached)
        assertEquals(StreamSurface.InTab, tree.uiState.value.streamSurface)
    }

    @Test
    fun fullSpaceToHome_docksPoppedStreamIntoItsTab() {
        tree.openTab(tab)
        tree.popOutStream(tab.id)
        var fullSpace by mutableStateOf(true)
        composeRule.setContent {
            HelixTheme {
                StreamSpaceSync(fullSpace, tree)
            }
        }
        composeRule.waitForIdle()
        assertTrue(tree.uiState.value.streamPoppedOut)

        composeRule.runOnIdle { fullSpace = false }
        composeRule.waitForIdle()
        assertFalse(tree.uiState.value.streamPoppedOut)
        assertFalse(tree.uiState.value.streamDetached)
        assertEquals(StreamSurface.InTab, tree.uiState.value.streamSurface)
    }

    @Test
    fun fullSpaceDock_returnsStreamToItsTab() {
        tree.openTab(tab)
        tree.popOutStream(tab.id)
        assertTrue(tree.uiState.value.streamPoppedOut)
        tree.dockStream()
        assertFalse(tree.uiState.value.streamPoppedOut)
        assertEquals(StreamSurface.InTab, tree.uiState.value.streamSurface)
    }

    @Test
    fun streamTabOpenedWhileDetachedWithoutOwner_adoptsOwner_andClosingItRequestsClose() {
        val windowId = DetachedStreamWindow.newWindowId()
        tree.detachStream(windowId, tabId = null)
        tree.openTab(tab)
        val surface = tree.uiState.value.streamSurface as StreamSurface.DetachedWindow
        assertEquals(tab.id, surface.tabId)
        val before = DetachedStreamWindow.closeRequests.value

        tree.closeTab(tab.id)
        assertEquals(windowId, DetachedStreamWindow.closeRequests.value.windowId)
        assertTrue(DetachedStreamWindow.closeRequests.value.sequence > before.sequence)
        assertTrue(tree.uiState.value.streamDetached)
    }

    @Test
    fun rekeyedStreamTab_takesOwnerFromTheOldAddressKeyedTab() {
        val windowId = DetachedStreamWindow.newWindowId()
        val unlisted = contentTab(
            TabKind.STREAM,
            hostName = "desktop",
            address = desktop.ip,
        )
        tree.openTab(unlisted)
        tree.detachStream(windowId, unlisted.id)

        tree.openTab(tab)
        val surface = tree.uiState.value.streamSurface as StreamSurface.DetachedWindow
        assertEquals(tab.id, surface.tabId)
        tree.closeTab(tab.id)
        assertEquals(windowId, DetachedStreamWindow.closeRequests.value.windowId)
    }

    private companion object {
        const val TYPED = "https://new.example.com"
        const val SAVED = "https://old.example.com"
    }
}
