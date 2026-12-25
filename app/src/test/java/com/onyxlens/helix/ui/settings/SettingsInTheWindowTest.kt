package com.onyxlens.helix.ui.settings

import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.lifecycleScope
import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.terminal.TerminalBufferRegistry
import com.onyxlens.helix.ui.FakeAuthManager
import com.onyxlens.helix.ui.FakeClipboardBridge
import com.onyxlens.helix.ui.FakeHomelabRepository
import com.onyxlens.helix.ui.FakeMoonlightStreamClient
import com.onyxlens.helix.ui.FakeSpatialProbe
import com.onyxlens.helix.ui.FakeTerminalTransport
import com.onyxlens.helix.ui.FakeWorkspaceTreeRepository
import com.onyxlens.helix.ui.dashboard.DashboardScreen
import com.onyxlens.helix.ui.layout.CockpitLayoutManager
import com.onyxlens.helix.ui.layout.CockpitLayoutMode
import com.onyxlens.helix.ui.layout.CockpitLayoutStore
import com.onyxlens.helix.ui.layout.LocalCockpitLayoutManager
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.SpatialViewModel
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.TreeViewModel
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The settings of a window, over both layouts: what was typed is only lost after a question, and so is the sign-in. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1200dp-h900dp")
class SettingsInTheWindowTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val auth = FakeAuthManager().apply { _sessionState.value = AuthSessionState(isAuthenticated = true) }
    private val layout by lazy { CockpitLayoutManager(NoStore, composeRule.activity.lifecycleScope) }

    /** How often Back found nothing to do in the app. */
    private var closed = 0

    private fun back() {
        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
    }

    private fun press(text: String) {
        composeRule.onNodeWithText(text).performClick()
        composeRule.waitForIdle()
    }

    private fun shows(text: String) = composeRule.onNodeWithText(text).assertExists()
    private fun showsNot(text: String) = composeRule.onNodeWithText(text).assertDoesNotExist()

    private fun openSettings(mode: CockpitLayoutMode) {
        if (mode == CockpitLayoutMode.TREE) {
            composeRule.onNodeWithContentDescription("Settings").performClick()
        } else {
            composeRule.onNodeWithContentDescription("Menu").performClick()
            composeRule.onNodeWithText("Settings").performClick()
        }
        composeRule.waitForIdle()
    }

    private fun type() {
        composeRule.onNode(isSelectable() and hasText("Servers")).performClick()
        composeRule.onNodeWithContentDescription("Termix").performTextReplacement(TYPED)
        composeRule.waitForIdle()
    }

    private fun assertTyped() = composeRule.onNodeWithContentDescription("Termix").assertTextContains(TYPED)

    @Test
    fun backOutOfPanels_asksFirst() = backAsksFirst(CockpitLayoutMode.PANELS)

    @Test
    fun backOutOfTree_asksFirst() = backAsksFirst(CockpitLayoutMode.TREE)

    private fun backAsksFirst(mode: CockpitLayoutMode) {
        show(mode)
        openSettings(mode)
        type()
        repeat(2) {
            back()
            shows("Leave without saving?")
            back()
            showsNot("Leave without saving?")
            assertTyped()
        }
        back()
        press("Leave")
        showsNot("Leave without saving?")
        composeRule.onNodeWithContentDescription("Termix").assertDoesNotExist()
        assertEquals("Leave is about the settings", 0, closed)
        back()
        assertEquals(1, closed)
    }

    @Test
    fun backOutOfTree_bringsTheQuestionToTheFront() {
        show(CockpitLayoutMode.TREE)
        openSettings(CockpitLayoutMode.TREE)
        type()
        composeRule.onNodeWithContentDescription("Alerts", substring = true).performClick()
        composeRule.onNodeWithContentDescription("Termix").assertDoesNotExist()
        back()
        shows("Leave without saving?")
        press("Keep editing")
        assertTyped()
        assertEquals(0, closed)
    }

    @Test
    fun whatWasTyped_goesAlong_whenAnotherWindowSwitchesTheLayout() {
        show(CockpitLayoutMode.TREE)
        openSettings(CockpitLayoutMode.TREE)
        type()
        for (mode in listOf(CockpitLayoutMode.PANELS, CockpitLayoutMode.TREE)) {
            composeRule.runOnUiThread { layout.setMode(mode) }
            composeRule.waitForIdle()
            assertTyped()
        }
        composeRule.runOnUiThread { layout.setMode(CockpitLayoutMode.PANELS) }
        composeRule.onNodeWithContentDescription("Close settings").performClick()
        press("Leave")
        composeRule.runOnUiThread { layout.setMode(CockpitLayoutMode.TREE) }
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Close Settings").assertDoesNotExist()
    }

    @Test
    fun signOutInTheMenu_asks_andNoLeavesEverythingAsItWas() {
        show(CockpitLayoutMode.PANELS)
        for (no in listOf({ press("Cancel") }, { back() })) {
            composeRule.onNodeWithContentDescription("Menu").performClick()
            press("Sign out")
            shows("Sign out of Helix?")
            no()
            showsNot("Sign out of Helix?")
            composeRule.onNodeWithContentDescription("Close settings").assertDoesNotExist()
            assertFalse(auth.signOutCalled)
        }
        assertEquals(0, closed)

        composeRule.onNodeWithContentDescription("Menu").performClick()
        press("Sign out")
        press("Sign out")
        assertTrue(auth.signOutCalled)
    }

    private fun show(mode: CockpitLayoutMode) {
        val repo = FakeWorkspaceTreeRepository()
        val displays = DisplayBackendDetector(FakeSpatialProbe())
        val dashboard = DashboardViewModel(
            authManager = auth,
            repository = FakeHomelabRepository().apply {
                _hosts.value = listOf(TermixHost(id = 1L, name = "core", ip = "192.0.2.10"))
            },
            displayBackendDetector = displays,
        )
        val buffers = TerminalBufferRegistry(composeRule.activity.lifecycleScope)
        val terminal = TerminalViewModel(FakeTerminalTransport(), repo, buffers)
        val workspace = WorkspaceViewModel(repo)
        val stream = StreamViewModel(FakeMoonlightStreamClient(), FakeClipboardBridge())
        val spatial = SpatialViewModel(displays)
        val tree = TreeViewModel(repo)
        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.addCallback { closed++ }
            layout.setMode(mode)
        }
        composeRule.setContent {
            HelixTheme {
                CompositionLocalProvider(LocalCockpitLayoutManager provides layout) {
                    DashboardScreen(
                        viewModel = dashboard,
                        terminalViewModel = terminal,
                        workspaceViewModel = workspace,
                        streamViewModel = stream,
                        spatialViewModel = spatial,
                        treeViewModel = tree,
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    private object NoStore : CockpitLayoutStore {
        override suspend fun read(): CockpitLayoutMode = CockpitLayoutMode.PANELS
        override suspend fun write(mode: CockpitLayoutMode) = Unit
    }

    private companion object {
        const val TYPED = "https://new.example.com"
    }
}
