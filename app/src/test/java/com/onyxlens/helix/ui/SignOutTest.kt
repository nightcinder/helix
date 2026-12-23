package com.onyxlens.helix.ui

import com.onyxlens.helix.core.model.SftpEntry
import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.core.terminal.TerminalEvent
import com.onyxlens.helix.terminal.TerminalBufferRegistry
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.TreeViewModel
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.state.endSignedInSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SignOutTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun signOut_stopsTheStreamClosesSessionsAndClearsWhatWasOpen() = runTest(testDispatcher) {
        val auth = FakeAuthManager()
        val stream = FakeMoonlightStreamClient()
        val terminals = FakeTerminalTransport()
        val workspace = FakeWorkspaceTreeRepository()
        val buffers = TerminalBufferRegistry(CoroutineScope(testDispatcher))
        val dashboard = DashboardViewModel(
            authManager = auth,
            repository = FakeHomelabRepository(),
            displayBackendDetector = DisplayBackendDetector(FakeDisplayProbe()),
            onSignOut = { endSignedInSession(stream, terminals, workspace, buffers) },
        )
        val terminal = TerminalViewModel(terminals, workspace, buffers)
        val panels = WorkspaceViewModel(workspace)
        val tree = TreeViewModel(workspace)
        advanceUntilIdle()

        stream.connect(StreamConfig())
        val tabId = terminal.openHostSshTab(TermixHost(id = 1L, name = "core", ip = "192.0.2.10"))
        advanceUntilIdle()
        terminals._events.emit(TerminalEvent.Output(tabId, "secret on screen"))
        advanceUntilIdle()
        buffers.publishDirty()
        val entry = SftpEntry(name = "test.txt", path = "/test.txt", isDirectory = false, sizeBytes = 1)
        panels.selectHost(1L)
        advanceUntilIdle()
        panels.openFile(entry)
        tree.openFile(1L, entry)
        advanceUntilIdle()
        assertNotNull(buffers.snapshots.value[tabId])
        assertNotNull(panels.uiState.value.activeDialog)
        assertNotNull(tree.uiState.value.fileEdit)

        dashboard.signOut()
        advanceUntilIdle()

        assertTrue(auth.signOutCalled)
        assertEquals("stream", StreamConnectionStatus.Disconnected, stream.state.value.status)
        assertEquals("terminal sessions", 1, terminals.disconnectAllCalls)
        assertNull("terminal screen", buffers.snapshots.value[tabId])
        assertTrue("terminal tabs", terminal.uiState.value.tabs.isEmpty())
        assertNull(terminal.uiState.value.activeTabId)
        assertTrue("containers", workspace.containersByHost.value.isEmpty())
        assertNull("open file", workspace.openFileContent.value)
        assertNull("Panels file dialog", panels.uiState.value.activeDialog)
        assertNull(panels.uiState.value.selectedHostId)
        assertNull("Tree file editor", tree.uiState.value.fileEdit)
    }
}
