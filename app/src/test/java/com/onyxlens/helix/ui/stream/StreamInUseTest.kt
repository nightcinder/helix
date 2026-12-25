package com.onyxlens.helix.ui.stream

import com.onyxlens.helix.core.model.StreamCodec
import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamResolution
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.ui.FakeClipboardBridge
import com.onyxlens.helix.ui.FakeMoonlightStreamClient
import com.onyxlens.helix.ui.cockpit.dockStreamChip
import com.onyxlens.helix.ui.state.StreamUiState
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.tree.TabsState
import com.onyxlens.helix.ui.tree.resolveEffectiveTreeTabs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The PC and the app that really stream are named, whichever window asks and whatever it has picked. */
@OptIn(ExperimentalCoroutinesApi::class)
class StreamInUseTest {

    private val core = TermixHost(id = 1, name = "core", ip = "192.0.2.10")
    private val nas = TermixHost(id = 2, name = "nas", ip = "192.0.2.30")
    private val client = FakeMoonlightStreamClient()
    private val underWay = listOf(
        StreamConnectionStatus.Connecting,
        StreamConnectionStatus.Pairing,
        StreamConnectionStatus.Connected,
        StreamConnectionStatus.Reconnecting,
    )
    private val session = StreamConfig(
        hostIp = core.ip,
        hostName = "core",
        appId = 2,
        appTitle = "Game",
        codec = StreamCodec.AV1,
        resolution = StreamResolution.QHD_1440P,
        replaceRunningApp = true,
        start = 7,
    )

    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun state(status: StreamConnectionStatus) =
        StreamConnectionState(status, StreamTransportMode.DIRECT_UDP, targetHostIp = core.ip, session = session)

    private fun openWindow() = StreamViewModel(client, FakeClipboardBridge())

    private fun StreamUiState.field(label: String) =
        dockStreamChip(this).fields.firstOrNull { it.label == label }?.value

    /** Back closes the app while the stream goes on, and the app is opened again. */
    @Test
    fun aWindowThatOpensDuringAStream_namesItAndHasItsSettings() = runTest {
        for (status in underWay) {
            client._state.value = state(status)
            val window = openWindow()
            advanceUntilIdle()
            val ui = window.uiState.value
            assertEquals(status.name, "core", ui.hostName)
            assertTrue(status.name, dockStreamChip(ui).label.startsWith("core"))
            assertEquals(status.name, "core", ui.field("Host"))
            assertEquals(status.name, "Game", ui.field("App"))
            assertEquals("no other PC is picked", client.state.value.targetHostIp, ui.config.hostIp)
            assertEquals(session.copy(replaceRunningApp = false, start = 0), ui.config)
        }
    }

    @Test
    fun aWindowThatOpensDuringAStream_canEndItAndLeaveIt() = runTest {
        client._state.value = state(StreamConnectionStatus.Connected)
        openWindow().disconnect()
        advanceUntilIdle()
        assertEquals(StreamConnectionStatus.Disconnected, client.state.value.status)

        client._state.value = state(StreamConnectionStatus.Reconnecting)
        val window = openWindow()
        advanceUntilIdle()
        window.selectHost(nas)
        advanceUntilIdle()
        assertEquals("it does not come back", StreamConnectionStatus.Disconnected, client.state.value.status)
    }

    @Test
    fun anotherPcPickedDuringAStream_doesNotRenameIt() {
        val picked = StreamUiState(selectedHost = nas, config = StreamConfig(hostIp = nas.ip, appTitle = "Desktop"))
        for (status in underWay) {
            val ui = picked.copy(streamState = state(status))
            assertEquals(status.name, "core", ui.field("Host"))
            assertEquals(status.name, "Game", ui.field("App"))
            assertEquals(status.name, session, ui.streamState.settingsInUse(ui.config))
        }
        for (status in StreamConnectionStatus.entries - underWay.toSet()) {
            val ui = picked.copy(streamState = state(status))
            assertEquals(status.name, "nas", ui.field("Host"))
            assertEquals(status.name, "Desktop", ui.field("App"))
        }
    }

    @Test
    fun aPcThatTermixDoesNotList_keepsItsOwnNameInTree() {
        val ui = StreamUiState(streamState = state(StreamConnectionStatus.Connected))
        for (hosts in listOf(emptyList(), listOf(nas))) {
            val tab = resolveEffectiveTreeTabs(TabsState(), ui, hosts).active
            assertEquals(null, tab?.hostId)
            assertTrue("${tab?.title}", tab?.title.orEmpty().contains("core"))
        }
    }
}
