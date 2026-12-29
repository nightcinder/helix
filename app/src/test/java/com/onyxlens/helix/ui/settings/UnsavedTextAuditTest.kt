package com.onyxlens.helix.ui.settings

import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.lifecycleScope
import com.onyxlens.helix.WithSettings
import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.core.model.AuthentikConfig
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.core.spatial.ExternalDisplayDescriptor
import com.onyxlens.helix.terminal.TerminalBufferRegistry
import com.onyxlens.helix.ui.FakeAuthManager
import com.onyxlens.helix.ui.FakeClipboardBridge
import com.onyxlens.helix.ui.FakeHomelabRepository
import com.onyxlens.helix.ui.FakeMoonlightStreamClient
import com.onyxlens.helix.ui.FakeSpatialProbe
import com.onyxlens.helix.ui.FakeTerminalTransport
import com.onyxlens.helix.ui.FakeWorkspaceTreeRepository
import com.onyxlens.helix.ui.cockpit.EmbeddedMediaHost
import com.onyxlens.helix.ui.cockpit.EmbeddedMediaState
import com.onyxlens.helix.ui.cockpit.LocalEmbeddedMediaHost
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
import com.onyxlens.helix.ui.tree.DetachedTreeWorkspace
import com.onyxlens.helix.ui.tree.TabKind
import com.onyxlens.helix.ui.tree.contentTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Unsaved typed text in Settings across narrow Back, layout switch, detached close, glasses unplug, and sign-out. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h800dp")
class UnsavedTextAuditTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val savedConfig = AuthentikConfig(
        termixBaseUrl = "https://termix.example.com",
        authentikBaseUrl = "https://auth.example.com",
        prometheusBaseUrl = "",
        grafanaBaseUrl = "",
    )

    private fun back() {
        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
    }

    @Test
    fun settingsNarrowBack_goesPageToListToQuestionToStay_keepingText() {
        val auth = FakeAuthManager().apply {
            _sessionState.value = AuthSessionState(isAuthenticated = true, config = savedConfig)
        }
        val displays = DisplayBackendDetector(FakeSpatialProbe())
        val dashboard = DashboardViewModel(auth, FakeHomelabRepository(), displays)
        val stream = StreamViewModel(FakeMoonlightStreamClient(), FakeClipboardBridge())
        val state = SettingsState().apply { open(SettingsSection.SERVERS) }
        composeRule.setContent {
            HelixTheme { SettingsPanel(dashboard, stream, state) }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Termix").performTextReplacement(TYPED)
        composeRule.waitForIdle()

        back()
        assertFalse(state.pageOpen)
        assertTrue(state.isOpen)
        assertEquals(TYPED, state.draft(SettingsField.TERMIX))

        back()
        composeRule.onNodeWithText("Leave without saving?").assertExists()
        assertTrue(state.isOpen)

        back()
        composeRule.onNodeWithText("Leave without saving?").assertDoesNotExist()
        assertTrue(state.isOpen)
        assertEquals(TYPED, state.draft(SettingsField.TERMIX))
    }

    @Test
    fun settingsLayoutSwitch_withUnsavedServerText_asksBeforeSwitching() {
        val auth = FakeAuthManager().apply {
            _sessionState.value = AuthSessionState(isAuthenticated = true, config = savedConfig)
        }
        val displays = DisplayBackendDetector(FakeSpatialProbe())
        val dashboard = DashboardViewModel(auth, FakeHomelabRepository(), displays)
        val stream = StreamViewModel(FakeMoonlightStreamClient(), FakeClipboardBridge())
        val layout = CockpitLayoutManager(NoStore, composeRule.activity.lifecycleScope)
        val state = SettingsState().apply {
            open(SettingsSection.SERVERS)
            type(SettingsField.TERMIX, TYPED, saved = savedConfig.termixBaseUrl)
            open(SettingsSection.LAYOUT)
        }
        composeRule.setContent {
            HelixTheme {
                CompositionLocalProvider(LocalCockpitLayoutManager provides layout) {
                    SettingsPanel(dashboard, stream, state)
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Tree").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Leave without saving?").assertExists()
        assertEquals(CockpitLayoutMode.PANELS, layout.mode.value)

        composeRule.onNodeWithText("Keep editing").performClick()
        composeRule.waitForIdle()
        assertEquals(CockpitLayoutMode.PANELS, layout.mode.value)
        assertEquals(TYPED, state.draft(SettingsField.TERMIX))

        composeRule.onNodeWithText("Tree").performScrollTo().performClick()
        composeRule.onNodeWithText("Leave").performClick()
        composeRule.waitForIdle()
        assertEquals(CockpitLayoutMode.TREE, layout.mode.value)
        assertFalse(state.hasUnsaved)
    }

    @Test
    fun detachedWindowClose_withUnsavedText_asksBeforeClosing() {
        val auth = FakeAuthManager().apply {
            _sessionState.value = AuthSessionState(isAuthenticated = true, config = savedConfig)
        }
        val displays = DisplayBackendDetector(FakeSpatialProbe())
        val dashboard = DashboardViewModel(auth, FakeHomelabRepository(), displays)
        val stream = StreamViewModel(FakeMoonlightStreamClient(), FakeClipboardBridge())
        lateinit var settings: SettingsState
        var finished = 0
        composeRule.setContent {
            HelixTheme {
                settings = rememberWindowSettings()
                WithSettings(settings, stream, dashboard) { Text("Detached content") }
            }
        }
        composeRule.runOnIdle {
            settings.open(SettingsSection.SERVERS)
            settings.type(SettingsField.TERMIX, TYPED, saved = savedConfig.termixBaseUrl)
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle { settings.leave { finished++ } }
        composeRule.waitForIdle()
        assertEquals(0, finished)
        composeRule.onNodeWithText("Leave without saving?").assertExists()

        composeRule.onNodeWithText("Keep editing").performClick()
        composeRule.waitForIdle()
        assertEquals(0, finished)
        assertEquals(TYPED, settings.draft(SettingsField.TERMIX))

        composeRule.runOnIdle { settings.leave { finished++ } }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Leave").performClick()
        composeRule.waitForIdle()
        assertEquals(1, finished)
    }

    @Test
    fun forgetAtSignOut_ignoresInitialAuthFalseToTrue_andClearsOnTrueToFalse() {
        val state = SettingsState().apply {
            open(SettingsSection.SERVERS)
            type(SettingsField.TERMIX, TYPED, saved = savedConfig.termixBaseUrl)
        }
        var signedIn by mutableStateOf(false)
        composeRule.setContent { ForgetAtSignOut(state, signedIn) }
        composeRule.waitForIdle()
        assertTrue("not signed in yet on recreate", state.hasUnsaved)

        signedIn = true
        composeRule.waitForIdle()
        assertTrue("restored sign-in keeps draft", state.hasUnsaved)

        signedIn = false
        composeRule.waitForIdle()
        assertFalse("actual sign-out clears draft", state.hasUnsaved)
        assertFalse(state.isOpen)
    }

    @Test
    fun settingsQuestion_disposedOffScreen_andMetBySecondQuestion_losesNothing() {
        val state = SettingsState().apply {
            open(SettingsSection.SERVERS)
            type(SettingsField.TERMIX, TYPED, saved = savedConfig.termixBaseUrl)
        }
        var signedOut = 0
        var left = 0
        state.leave { left++ }
        assertEquals(SettingsQuestion.LEAVE, state.question)
        state.askToSignOut { signedOut++ }
        assertEquals(SettingsQuestion.SIGN_OUT, state.question)
        state.stay()
        assertNull(state.question)
        assertEquals(0, signedOut)
        assertEquals(0, left)
        assertTrue(state.isOpen)
        assertEquals(TYPED, state.draft(SettingsField.TERMIX))

        state.askToSignOut { signedOut++ }
        state.leave { left++ }
        assertEquals(SettingsQuestion.LEAVE, state.question)
        state.stay()
        assertEquals(0, signedOut)
        assertEquals(0, left)
        assertEquals(TYPED, state.draft(SettingsField.TERMIX))
    }

    @Test
    fun typedOnTheGlasses_thenUnplugged_thePhoneAsksBeforeItCloses() {
        var exited = 0
        var plugged by mutableStateOf(true)
        lateinit var phone: SettingsState
        lateinit var glasses: SettingsState
        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.addCallback { exited++ }
        }
        composeRule.setContent {
            CompositionLocalProvider(LocalWindowSettings provides rememberSettingsState()) {
                if (plugged) glasses = rememberSettingsState()
                phone = rememberWindowSettings()
            }
        }
        composeRule.runOnIdle {
            glasses.open(SettingsSection.SERVERS)
            glasses.type(SettingsField.TERMIX, TYPED, saved = savedConfig.termixBaseUrl)
            plugged = false
        }
        composeRule.waitForIdle()
        back()
        assertEquals(0, exited)
        assertEquals(TYPED, phone.draft(SettingsField.TERMIX))
        assertEquals(SettingsQuestion.LEAVE, phone.question)
    }

    @Test
    fun serversPage_refusedSave_thenExternalSettle_doesNotClaimSaved() {
        val auth = FakeAuthManager().apply {
            _sessionState.value = AuthSessionState(isAuthenticated = true, config = savedConfig)
        }
        val displays = DisplayBackendDetector(FakeSpatialProbe())
        val dashboard = DashboardViewModel(auth, FakeHomelabRepository(), displays)
        val stream = StreamViewModel(FakeMoonlightStreamClient(), FakeClipboardBridge())
        val state = SettingsState().apply { open(SettingsSection.SERVERS) }
        composeRule.setContent {
            HelixTheme { SettingsPanel(dashboard, stream, state) }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithContentDescription("Termix").performTextReplacement("bad-url")
        composeRule.onNodeWithText("Save").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Start with https://").assertExists()

        auth._sessionState.value = auth._sessionState.value.copy(
            config = savedConfig.copy(termixBaseUrl = "bad-url"),
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Saved").assertDoesNotExist()
    }

    @Test
    fun panelsHomeSpace_dockAreaTabsMediaAndAlerts_askBeforeDroppingUnsavedText() {
        val auth = FakeAuthManager().apply {
            _sessionState.value = AuthSessionState(isAuthenticated = true, config = savedConfig)
        }
        val repo = FakeWorkspaceTreeRepository()
        val displays = DisplayBackendDetector(FakeSpatialProbe(xrPresent = true))
        val dashboard = DashboardViewModel(
            auth,
            FakeHomelabRepository().apply { _hosts.value = listOf(TermixHost(1L, "core", "192.0.2.10")) },
            displays,
        )
        val buffers = TerminalBufferRegistry(composeRule.activity.lifecycleScope)
        val terminal = TerminalViewModel(FakeTerminalTransport(), repo, buffers)
        val workspace = WorkspaceViewModel(repo)
        val stream = StreamViewModel(FakeMoonlightStreamClient(), FakeClipboardBridge())
        val spatial = SpatialViewModel(displays).apply { detectDisplayBackend() }
        val media = stubMediaHost()
        composeRule.setContent {
            HelixTheme {
                CompositionLocalProvider(LocalEmbeddedMediaHost provides media) {
                    DashboardScreen(
                        viewModel = dashboard,
                        terminalViewModel = terminal,
                        workspaceViewModel = workspace,
                        streamViewModel = stream,
                        spatialViewModel = spatial,
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Menu").performClick()
        composeRule.onNodeWithText("Settings").performClick()
        composeRule.onNode(isSelectable() and hasText("Servers")).performClick()
        composeRule.onNodeWithContentDescription("Termix").performTextReplacement(TYPED)
        composeRule.waitForIdle()

        for (wayOut in listOf(
            { composeRule.onNode(isSelectable() and hasText("Workspace")).performClick() },
            { composeRule.onNodeWithContentDescription("Media", substring = true).performClick() },
            { composeRule.onNodeWithContentDescription("Alerts", substring = true).performClick() },
        )) {
            wayOut()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Leave without saving?").assertExists()
            composeRule.onNodeWithText("Keep editing").performClick()
            composeRule.waitForIdle()
        }

        composeRule.onNode(isSelectable() and hasText("Workspace")).performClick()
        composeRule.onNodeWithText("Leave").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Close settings").assertDoesNotExist()
        composeRule.onNode(isSelectable() and isSelected() and hasText("Workspace")).assertExists()
    }

    @Test
    fun narrowTree_backFromListPane_bringsSettingsTabAndQuestionToFront() {
        val auth = FakeAuthManager().apply {
            _sessionState.value = AuthSessionState(isAuthenticated = true, config = savedConfig)
        }
        val repo = FakeWorkspaceTreeRepository()
        val displays = DisplayBackendDetector(FakeSpatialProbe())
        val dashboard = DashboardViewModel(
            auth,
            FakeHomelabRepository().apply { _hosts.value = listOf(TermixHost(1L, "core", "192.0.2.10")) },
            displays,
        )
        val buffers = TerminalBufferRegistry(composeRule.activity.lifecycleScope)
        val terminal = TerminalViewModel(FakeTerminalTransport(), repo, buffers)
        val workspace = WorkspaceViewModel(repo)
        val stream = StreamViewModel(FakeMoonlightStreamClient(), FakeClipboardBridge())
        val spatial = SpatialViewModel(displays)
        val tree = TreeViewModel(repo)
        val layout = CockpitLayoutManager(NoStore, composeRule.activity.lifecycleScope)
        var exited = 0
        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.addCallback { exited++ }
            layout.setMode(CockpitLayoutMode.TREE)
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
        composeRule.onNodeWithContentDescription("Menu").performClick()
        composeRule.onNodeWithText("Settings").performClick()
        composeRule.waitForIdle()
        composeRule.onNode(isSelectable() and hasText("Servers")).performClick()
        composeRule.onNodeWithContentDescription("Termix").performTextReplacement(TYPED)
        composeRule.waitForIdle()

        // 1st Back: page -> Settings list; 2nd Back: Detail pane -> Tree list pane; 3rd Back: asks on Settings tab.
        back()
        back()
        composeRule.onNodeWithText("Leave without saving?").assertDoesNotExist()
        back()
        composeRule.onNodeWithText("Leave without saving?").assertExists()
        assertEquals(0, exited)
        composeRule.onNodeWithText("Keep editing").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Leave without saving?").assertDoesNotExist()
    }

    @Test
    fun glassesPluggedIn_phoneBackAsksOnSettingsWithoutDismissingTrackpad() {
        val auth = FakeAuthManager().apply {
            _sessionState.value = AuthSessionState(isAuthenticated = true, config = savedConfig)
        }
        val repo = FakeWorkspaceTreeRepository()
        val displays = DisplayBackendDetector(
            FakeSpatialProbe(externalDisplays = listOf(ExternalDisplayDescriptor(2, "URXR ONE"))),
        )
        val dashboard = DashboardViewModel(auth, FakeHomelabRepository(), displays)
        val buffers = TerminalBufferRegistry(composeRule.activity.lifecycleScope)
        val terminal = TerminalViewModel(FakeTerminalTransport(), repo, buffers)
        val workspace = WorkspaceViewModel(repo)
        val stream = StreamViewModel(FakeMoonlightStreamClient(), FakeClipboardBridge())
        val spatial = SpatialViewModel(displays).apply {
            detectDisplayBackend()
            setUrxrPresentationActive(true)
        }
        val sharedSettings = SettingsState().apply {
            open(SettingsSection.SERVERS)
            type(SettingsField.TERMIX, TYPED, saved = savedConfig.termixBaseUrl)
        }
        var exited = 0
        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.addCallback { exited++ } }
        composeRule.setContent {
            HelixTheme {
                CompositionLocalProvider(LocalWindowSettings provides sharedSettings) {
                    DashboardScreen(
                        viewModel = dashboard,
                        terminalViewModel = terminal,
                        workspaceViewModel = workspace,
                        streamViewModel = stream,
                        spatialViewModel = spatial,
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Exit").assertExists()

        back()
        assertEquals(0, exited)
        assertEquals(SettingsQuestion.LEAVE, sharedSettings.question)
        assertEquals(TYPED, sharedSettings.draft(SettingsField.TERMIX))
        composeRule.onNodeWithText("Exit").assertExists()
    }

    @Test
    fun detachedTreeWindowClose_fromAnotherTab_bringsSettingsQuestionToFront() {
        val auth = FakeAuthManager().apply {
            _sessionState.value = AuthSessionState(isAuthenticated = true, config = savedConfig)
        }
        val repo = FakeWorkspaceTreeRepository()
        val displays = DisplayBackendDetector(FakeSpatialProbe())
        val dashboard = DashboardViewModel(auth, FakeHomelabRepository(), displays)
        val buffers = TerminalBufferRegistry(composeRule.activity.lifecycleScope)
        val terminal = TerminalViewModel(FakeTerminalTransport(), repo, buffers)
        val stream = StreamViewModel(FakeMoonlightStreamClient(), FakeClipboardBridge())
        val tree = TreeViewModel(repo)
        val settings = SettingsState().apply {
            open(SettingsSection.SERVERS)
            type(SettingsField.TERMIX, TYPED, saved = savedConfig.termixBaseUrl)
        }
        var finished = 0
        composeRule.setContent {
            HelixTheme {
                CompositionLocalProvider(LocalWindowSettings provides settings) {
                    DetachedTreeWorkspace(
                        dashboardViewModel = dashboard,
                        terminalViewModel = terminal,
                        streamViewModel = stream,
                        treeViewModel = tree,
                        monitoringViewModel = null,
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnUiThread { tree.openTab(contentTab(TabKind.ALERTS)) }
        composeRule.waitForIdle()

        composeRule.runOnIdle { settings.leave { finished++ } }
        composeRule.waitForIdle()
        assertEquals(0, finished)
        assertEquals(TabKind.SETTINGS, tree.uiState.value.tabs.active?.kind)
        composeRule.onNodeWithText("Leave without saving?").assertExists()

        composeRule.onNodeWithText("Leave").performClick()
        composeRule.waitForIdle()
        assertEquals(1, finished)
    }

    private fun stubMediaHost() = object : EmbeddedMediaHost {
        override val id: String = "media"
        override val providesOwnVideoSurface: Boolean = false

        @Composable
        override fun isAvailable(): Boolean = true

        @Composable
        override fun hasVideo(): Boolean = false

        @Composable
        override fun Content(state: EmbeddedMediaState, modifier: Modifier) = Text("Media", modifier)
    }

    private object NoStore : CockpitLayoutStore {
        override suspend fun read(): CockpitLayoutMode = CockpitLayoutMode.PANELS
        override suspend fun write(mode: CockpitLayoutMode) = Unit
    }

    private companion object {
        const val TYPED = "https://typed.example.com"
    }
}
