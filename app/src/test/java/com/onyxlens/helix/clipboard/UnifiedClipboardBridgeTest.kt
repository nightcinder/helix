package com.onyxlens.helix.clipboard

import com.onyxlens.helix.core.model.ClipboardSource
import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.TerminalSessionConfig
import com.onyxlens.helix.core.terminal.TerminalEvent
import com.onyxlens.helix.core.terminal.TerminalTransport
import com.onyxlens.helix.stream.StreamRoutes
import com.onyxlens.helix.stream.TailnetStreamTarget
import com.onyxlens.helix.stream.nv.NvGateway
import com.onyxlens.helix.tailnet.TailnetAccess
import com.onyxlens.helix.stream.nv.NvLaunch
import com.onyxlens.helix.stream.nv.PairResult
import com.onyxlens.helix.stream.nv.PairingCheck
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class UnifiedClipboardBridgeTest {

    private val directGateway = FakeClipboardGateway()
    private lateinit var memoryAdapter: InMemoryClipboardAdapter
    private lateinit var fakeTerminalTransport: FakeTerminalTransport
    private lateinit var bridge: UnifiedClipboardBridge
    private var activeTabId: String? = "tab-ssh-main"

    @Before
    fun setUp() {

        memoryAdapter = InMemoryClipboardAdapter()
        fakeTerminalTransport = FakeTerminalTransport()

        bridge = UnifiedClipboardBridge(
            clipboardAdapter = memoryAdapter,
            terminalTransport = fakeTerminalTransport,
            activeTabProvider = { activeTabId },
            routes = StreamRoutes(directGateway, directProbe = { _, _ -> true }),
            streamConfigProvider = { StreamConfig(hostIp = "192.0.2.20") },
            mainDispatcher = Dispatchers.Unconfined,
        )
    }

    @Test
    fun pullFromRemote_updatesLocalAdapterAndState() = runBlocking {
        directGateway.remoteText = "from the PC"

        val result = bridge.pullFromRemote()
        assertTrue(result.isSuccess)
        assertEquals("from the PC", result.getOrThrow())
        assertEquals("from the PC", memoryAdapter.getText())

        val state = bridge.state.value
        assertEquals("from the PC", state.lastSyncedText)
        assertEquals(ClipboardSource.HOST_REMOTE, state.lastSource)
        assertFalse(state.isSyncing)
    }

    @Test
    fun pushToRemote_preventsEchoLoopsForIdenticalContent() = runBlocking {
        assertTrue(bridge.pushToRemote("test content").isSuccess)
        assertTrue(bridge.pushToRemote("test content").isSuccess)
        assertEquals(listOf("192.0.2.20" to "test content"), directGateway.setCalls)
        assertEquals(ClipboardSource.ANDROID, bridge.state.value.lastSource)
    }

    @Test
    fun pasteToActiveTerminal_wrapsInBracketedPasteEscapeCodes() = runBlocking {
        val result = bridge.pasteToActiveTerminal("sudo apt update\nsudo apt upgrade")
        assertTrue(result.isSuccess)

        val sent = fakeTerminalTransport.sentInputs
        assertEquals(1, sent.size)
        assertEquals("tab-ssh-main", sent[0].tabId)
        assertEquals(
            "\u001B[200~sudo apt update\nsudo apt upgrade\u001B[201~",
            sent[0].data,
        )

        assertEquals("sudo apt update\nsudo apt upgrade", bridge.state.value.lastSyncedText)
        assertEquals(ClipboardSource.SSH_TERMINAL, bridge.state.value.lastSource)
    }

    @Test
    fun onLocalClipboardChanged_autoSyncsWhenEnabled() = runBlocking {
        bridge.setAutoSync(true)
        val res = bridge.onLocalClipboardChanged("new snippet", ClipboardSource.ANDROID)
        assertTrue(res.isSuccess)

        // When source is HOST_REMOTE, it does not re-push to remote (avoiding infinite remote loop)
        bridge.onLocalClipboardChanged("remote snippet", ClipboardSource.HOST_REMOTE)
        assertEquals(listOf("192.0.2.20" to "new snippet"), directGateway.setCalls)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun offLanClipboardPullAndPushUseTailnetGatewayWithoutEcho() = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        try {
            val fakeGateway = FakeClipboardGateway(remoteText = "from-win-clipboard")
            val testScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
            val liveAdapter = InMemoryClipboardAdapter()
            var prepared = 0
            val tailnet = object : TailnetAccess {
                override suspend fun prepareStream(quiet: Boolean) { prepared++ }
                override fun openStreamForward(protocol: String, port: Int) = error("Unexpected media relay")
                override fun closeStreamForward(protocol: String, port: Int) = error("Unexpected media relay")
            }
            val nvBridge = UnifiedClipboardBridge(
                clipboardAdapter = liveAdapter,
                terminalTransport = fakeTerminalTransport,
                activeTabProvider = { activeTabId },
                routes = StreamRoutes(
                    directGateway,
                    fakeGateway,
                    tailnet,
                    TailnetStreamTarget("192.0.2.20", "desktop.example.ts.net"),
                    directProbe = { _, _ -> false },
                ),
                streamConfigProvider = { StreamConfig(hostIp = "192.0.2.20") },
                canAutoPushProvider = { true },
                bridgeScope = testScope,
                mainDispatcher = Dispatchers.Unconfined,
                ioDispatcher = Dispatchers.Unconfined,
            )

            // 1. Pull updates local adapter; echo suppression ensures PrimaryClip listener doesn't re-POST it.
            val pulled = nvBridge.pullFromRemote()
            assertTrue(pulled.isSuccess)
            assertEquals("from-win-clipboard", liveAdapter.getText())
            assertEquals(0, fakeGateway.setCalls.size)

            // 2. Local copy with autoSync enabled triggers automatic push to 192.0.2.20.
            liveAdapter.setText("copied-on-aura")
            assertEquals(listOf("192.0.2.20" to "copied-on-aura"), fakeGateway.setCalls.toList())

            // 3. Disabling autoSync skips auto-push on copy, while manual pushLocalClipboard() pushes current clip.
            nvBridge.setAutoSync(false)
            liveAdapter.setText("manual-push-text")
            assertEquals(1, fakeGateway.setCalls.size)

            val pushed = nvBridge.pushLocalClipboard()
            assertTrue(pushed.isSuccess)
            assertEquals(2, fakeGateway.setCalls.size)
            assertEquals("192.0.2.20" to "manual-push-text", fakeGateway.setCalls.last())
            assertEquals(3, prepared)
            assertTrue(directGateway.setCalls.isEmpty())
            testScope.cancel()
        } finally {
            Dispatchers.resetMain()
        }
    }

    private class FakeClipboardGateway(var remoteText: String = "") : NvGateway {
        val setCalls = CopyOnWriteArrayList<Pair<String, String>>()
        override suspend fun checkPairing(host: String): PairingCheck = PairingCheck.Paired
        override suspend fun pair(host: String, pin: String): PairResult = PairResult.PinWrong
        override suspend fun launch(host: String, config: StreamConfig, launchQueryParams: String): NvLaunch =
            error("unused")
        override suspend fun unpair(host: String) = error("unused")
        override suspend fun getClipboard(host: String): String = remoteText
        override suspend fun setClipboard(host: String, text: String) {
            remoteText = text
            setCalls.add(host to text)
        }
    }

    private data class SentInput(val tabId: String, val data: String)

    private class FakeTerminalTransport : TerminalTransport {
        val sentInputs = CopyOnWriteArrayList<SentInput>()
        override val events: Flow<TerminalEvent> = emptyFlow()
        override suspend fun connect(config: TerminalSessionConfig) {}
        override suspend fun sendInput(tabId: String, data: String) {
            sentInputs.add(SentInput(tabId, data))
        }
        override suspend fun resize(tabId: String, cols: Int, rows: Int) {}
        override suspend fun attachTmux(tabId: String, session: String) {}
        override suspend fun detachTmux(tabId: String) {}
        override suspend fun disconnect(tabId: String) {}
    }
}
