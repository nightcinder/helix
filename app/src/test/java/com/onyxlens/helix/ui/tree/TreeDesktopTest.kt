package com.onyxlens.helix.ui.tree

import com.onyxlens.helix.TestSite
import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.core.model.HostPluginSettings
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.SelkiesHostSettings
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
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.DesktopSession
import com.onyxlens.helix.ui.state.DesktopViewModel
import com.onyxlens.helix.ui.state.FakeDesktopProxyFactory
import com.onyxlens.helix.ui.state.FakeSelkiesApi
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.TreeViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TreeDesktopTest {
    init {
        TestSite.apply()
    }

    private val dispatcher = StandardTestDispatcher()
    private val host = TermixHost(
        id = 20L,
        name = "desktop",
        ip = "192.0.2.20",
        pluginSettings = HostPluginSettings(SelkiesHostSettings(enableSelkies = true)),
    )
    private val auth = FakeAuthManager()
    private val repo = FakeHomelabRepository()
    private val api = FakeSelkiesApi()
    private val factory = FakeDesktopProxyFactory()
    private val tree = TreeViewModel(FakeWorkspaceTreeRepository())
    private lateinit var desktop: DesktopViewModel
    private lateinit var controller: TreeController

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        auth._sessionState.value = AuthSessionState(isAuthenticated = true)
        repo._hosts.value = listOf(host)
        desktop = DesktopViewModel(api, factory, auth, CoroutineScope(Dispatchers.Unconfined))
        val dashboard = DashboardViewModel(auth, repo, DisplayBackendDetector(FakeSpatialProbe()))
        val workspace = FakeWorkspaceTreeRepository()
        val terminal = TerminalViewModel(
            FakeTerminalTransport(),
            workspace,
            TerminalBufferRegistry(CoroutineScope(dispatcher)),
        )
        val stream = StreamViewModel(FakeMoonlightStreamClient(), FakeClipboardBridge())
        controller = TreeController(tree, terminal, stream, dashboard, desktop)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun TestScope.openDesktop() {
        advanceUntilIdle()
        assertTrue(controller.perform(TreeNode.Host(host, HostStatus.ONLINE), NodeAction.DESKTOP))
        advanceUntilIdle()
        assertEquals(TabKind.DESKTOP, tree.uiState.value.tabs.active?.kind)
        assertEquals(host.id, desktop.uiState.value.activeHostId)
        assertTrue(desktop.uiState.value.session(host.id) is DesktopSession.Ready)
    }

    @Test
    fun openingAndClosingSettingsOrMediaOverDesktop_keepsDesktopSelected() = runTest(dispatcher) {
        openDesktop()
        for (kind in listOf(TabKind.SETTINGS, TabKind.MEDIA)) {
            assertTrue(controller.openGlobal(kind))
            advanceUntilIdle()
            assertEquals(kind, tree.uiState.value.tabs.active?.kind)
            assertEquals(host.id, desktop.uiState.value.activeHostId)

            controller.close(tree.uiState.value.tabs.active!!)
            advanceUntilIdle()
            assertEquals(TabKind.DESKTOP, tree.uiState.value.tabs.active?.kind)
            assertEquals(host.id, desktop.uiState.value.activeHostId)
        }
    }

    @Test
    fun switchingToNonAsideTabsOverDesktop_stillDeactivatesDesktop() = runTest(dispatcher) {
        openDesktop()
        assertTrue(controller.openGlobal(TabKind.FILES))
        advanceUntilIdle()
        assertNull(desktop.uiState.value.activeHostId)

        assertTrue(controller.openGlobal(TabKind.SETTINGS))
        advanceUntilIdle()
        assertNull(desktop.uiState.value.activeHostId)

        val desktopTab = tree.uiState.value.tabs.tabs.single { it.kind == TabKind.DESKTOP }
        controller.select(desktopTab)
        assertEquals(host.id, desktop.uiState.value.activeHostId)
    }

    @Test
    fun closingDesktopTabWhileAsideOpen_leavesNoDesktopSelectedAfterAsideCloses() = runTest(dispatcher) {
        openDesktop()
        assertTrue(controller.openGlobal(TabKind.SETTINGS))
        val desktopTab = tree.uiState.value.tabs.tabs.single { it.kind == TabKind.DESKTOP }
        val asideTab = tree.uiState.value.tabs.active!!
        controller.close(desktopTab)
        advanceUntilIdle()
        assertNull(desktop.uiState.value.activeHostId)
        assertNull(desktop.uiState.value.session(host.id))
        assertNull(tree.uiState.value.tabs.tabs.firstOrNull { it.kind == TabKind.DESKTOP })

        controller.close(asideTab)
        advanceUntilIdle()
        assertNull(desktop.uiState.value.activeHostId)
        assertTrue(tree.uiState.value.tabs.active == null)
    }

    @Test
    fun closingAsideAfterSignOutSessionEnd_leavesNoStaleDesktopSelected() = runTest(dispatcher) {
        openDesktop()
        assertTrue(controller.openGlobal(TabKind.SETTINGS))
        val asideTab = tree.uiState.value.tabs.active!!
        auth._sessionState.value = AuthSessionState(isAuthenticated = false)
        advanceUntilIdle()
        assertNull(desktop.uiState.value.activeHostId)
        assertTrue(desktop.uiState.value.sessions.isEmpty())

        controller.close(asideTab)
        advanceUntilIdle()
        assertNull(desktop.uiState.value.activeHostId)
        val active = tree.uiState.value.tabs.active
        if (active?.kind == TabKind.DESKTOP) {
            assertNull(desktop.uiState.value.session(active.hostId))
        }
    }

    @Test
    fun layoutSyncIntoTree_keepsAnAsideOverDesktop_andSelectsDesktopOtherwise() {
        val desktopTab = contentTab(TabKind.DESKTOP, host.id, host.displayName)
        for (aside in listOf(TabKind.SETTINGS, TabKind.MEDIA)) {
            val overDesktop = TabsState().open(desktopTab).open(contentTab(aside))
            assertNull(desktopTabToSync(overDesktop, host, host.id))
        }

        val desktopActive = TabsState().open(desktopTab)
        assertNull(desktopTabToSync(desktopActive, host, host.id))

        val filesActive = TabsState()
            .open(desktopTab)
            .open(contentTab(TabKind.FILES, host.id, host.displayName))
        assertEquals(desktopTab, desktopTabToSync(filesActive, host, host.id))

        val empty = TabsState()
        assertEquals(desktopTab, desktopTabToSync(empty, host, host.id))
        assertNull(desktopTabToSync(empty, host, activeHostId = null))
        assertNull(desktopTabToSync(empty, host.copy(pluginSettings = null), host.id))
    }
}
