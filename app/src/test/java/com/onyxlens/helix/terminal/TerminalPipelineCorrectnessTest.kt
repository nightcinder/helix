package com.onyxlens.helix.terminal

import com.onyxlens.helix.core.api.TermixApi
import com.onyxlens.helix.core.api.WsTicket
import com.onyxlens.helix.core.model.TerminalConnectionState
import com.onyxlens.helix.core.model.TerminalSessionConfig
import com.onyxlens.helix.core.model.TerminalTarget
import com.onyxlens.helix.core.terminal.TerminalEvent
import com.onyxlens.helix.core.terminal.TerminalTransport
import com.onyxlens.helix.ui.FakeWorkspaceTreeRepository
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.terminal.buildTerminalAnnotatedString
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class TerminalPipelineCorrectnessTest {

    @Test
    fun splitMidEscapeSequencesAcrossPackets_matchesSingleShotFeed() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)
        try {
            val stream = "\u001B]2;helix-split-title\u001B\\" +
                "\u001B[?2004h" +
                "\u001B[38;2;12;34;56mCOLOR\u001B[0m" +
                "\u001B[2;5HXY"

            val reference = Vt100ScreenBuffer()
            reference.write(stream)

            val transport = BurstTransport()
            val registry = TerminalBufferRegistry(
                defaultScope = CoroutineScope(testDispatcher),
                frameScheduler = TerminalFrameScheduler { delay(FRAME_MS) },
            )
            registry.attach(transport)

            // Emit one Char per packet so every ESC, CSI, SGR, DEC mode, and OSC sequence is split.
            for (ch in stream) {
                transport.emitOutput("tab-1", ch.toString())
            }
            advanceUntilIdle()

            val snap = registry.snapshots.value["tab-1"]!!
            assertSnapshotsEqual(reference.snapshot.value, snap)
            assertEquals("helix-split-title", snap.title)
            assertTrue(snap.bracketedPasteMode)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun splitMidUtf8BytesAcrossPackets_decodesWithoutReplacementChars() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)
        try {
            val text = "caf\u00E9 \u2500\u2514\u2500 \u4E2D\u6587 \uD83D\uDE80 \u001B[32mok\u001B[0m\r\n"
            val allBytes = text.toByteArray(Charsets.UTF_8)

            val reference = Vt100ScreenBuffer()
            reference.write(text)

            val registry = TerminalBufferRegistry(
                defaultScope = CoroutineScope(testDispatcher),
                frameScheduler = TerminalFrameScheduler { delay(FRAME_MS) },
            )
            // Feed 1 byte at a time so 2-byte, 3-byte, and 4-byte UTF-8 sequences are split across packets.
            for (b in allBytes) {
                registry.enqueueBytes("tab-utf8", byteArrayOf(b))
            }
            advanceUntilIdle()

            val snap = registry.snapshots.value["tab-utf8"]!!
            assertFalse(
                "Split UTF-8 produced replacement character: ${snap.visibleText}",
                snap.visibleText.contains('\uFFFD'),
            )
            assertSnapshotsEqual(reference.snapshot.value, snap)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun splitSurrogatePairAcrossStringPackets_keepsSingleCellAndMatchesReference() {
        val reference = Vt100ScreenBuffer(initialCols = 20, initialRows = 3)
        reference.write("A\uD83D\uDE80B")

        val split = Vt100ScreenBuffer(initialCols = 20, initialRows = 3)
        split.write("A\uD83D")
        split.write("\uDE80B")

        assertSnapshotsEqual(reference.snapshot.value, split.snapshot.value)
        assertEquals("A\uD83D\uDE80B", split.getLineText(0))
        assertEquals(3, split.cursorCol)
    }

    @Test
    fun transportBinaryFramesSplitMidUtf8_andOffloadedOffReaderThread() = runBlocking {
        var fakeSocket: FakeSocket? = null
        val factory = WebSocket.Factory { request, listener ->
            FakeSocket(request, listener).also { fakeSocket = it }
        }
        val api = Proxy.newProxyInstance(
            TermixApi::class.java.classLoader,
            arrayOf(TermixApi::class.java),
        ) { _, method, _ ->
            if (method.name == "createWsTicket") WsTicket(ticket = "t1")
            else throw UnsupportedOperationException(method.name)
        } as TermixApi

        val parseThreads = CopyOnWriteArrayList<String>()
        val transportScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val countingDispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
                Dispatchers.Default.dispatch(context) {
                    parseThreads.add(Thread.currentThread().name)
                    block.run()
                }
            }
        }
        val transport = TermixWebSocketTerminalTransport(
            client = factory,
            termixApi = api,
            baseUrlProvider = { "https://termix.test" },
            scope = transportScope,
            eventDispatcher = countingDispatcher,
        )

        val payload = "\u001B[1;36m├── \uD83D\uDE80\u001B[0m done\r\n"
        val rawBytes = payload.toByteArray(Charsets.UTF_8)
        val collected = StringBuilder()
        val doneLatch = CountDownLatch(1)
        val collectJob = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
            transport.events.collect { ev ->
                if (ev is TerminalEvent.Output) {
                    collected.append(ev.data)
                    if (collected.toString().contains("done\r\n")) {
                        doneLatch.countDown()
                    }
                }
            }
        }

        transport.connect(
            TerminalSessionConfig(
                tabId = "tab-bin",
                target = TerminalTarget.SshHost(hostId = 1, hostName = "core"),
            ),
        )
        val ws = fakeSocket!!
        val callerThread = Thread.currentThread().name
        // Feed binary WebSocket frames split 1 byte at a time from caller thread.
        for (b in rawBytes) {
            ws.listener.onMessage(ws, byteArrayOf(b).toByteString())
        }

        assertTrue(doneLatch.await(3, TimeUnit.SECONDS))
        assertEquals(payload, collected.toString())
        assertTrue(parseThreads.isNotEmpty())
        assertTrue(parseThreads.none { it == callerThread })

        collectJob.cancel()
        transport.disconnectAll()
        transportScope.cancel()
    }

    @Test
    fun burstOrderingAndLosslessness_finalStateMatchesSingleShotFeed() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)
        try {
            val packets = ArrayList<String>(2_000)
            val fullStream = StringBuilder()
            for (i in 0 until 2_000) {
                val packet = when (i % 4) {
                    0 -> "\u001B[38;5;${(i % 200) + 16}mline-$i\u001B[0m\r\n"
                    1 -> "plain-$i\r\n"
                    2 -> "overwrite-$i\rreplaced-$i\u001B[K\r\n"
                    else -> "\u001B[1mbold-$i\u001B[0m\r\n"
                }
                packets.add(packet)
                fullStream.append(packet)
            }

            val reference = Vt100ScreenBuffer(initialCols = 80, initialRows = 24)
            reference.write(fullStream.toString())

            val transport = BurstTransport()
            val registry = TerminalBufferRegistry(
                defaultScope = CoroutineScope(testDispatcher),
                frameScheduler = TerminalFrameScheduler { delay(FRAME_MS) },
            )
            registry.attach(transport)

            for (pkt in packets) {
                transport.emitOutput("tab-burst", pkt)
            }
            advanceUntilIdle()

            val actual = registry.snapshots.value["tab-burst"]!!
            assertSnapshotsEqual(reference.snapshot.value, actual)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun burstCoalescing_publishesAtMostOncePerFrame() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)
        try {
            val frameGate = ManualFrameScheduler()
            val transport = BurstTransport()
            val registry = TerminalBufferRegistry(
                defaultScope = CoroutineScope(testDispatcher),
                frameScheduler = frameGate,
            )
            registry.attach(transport)

            val publishedSnapshots = mutableListOf<TerminalScreenSnapshot>()
            val collectorJob = launch {
                registry.snapshots.collect { snaps ->
                    snaps["tab-frame"]?.let { publishedSnapshots.add(it) }
                }
            }
            runCurrent()

            // Leading-edge publish for frame 0
            transport.emitOutput("tab-frame", "init\r\n")
            runCurrent()
            assertEquals(1, publishedSnapshots.size)

            // Emit 50 individual updates across separate coroutines within the same frame window.
            for (i in 1..50) {
                transport.emitOutput("tab-frame", "msg-$i\r\n")
                runCurrent()
            }
            // Must NOT have published again before frame 1 tick.
            assertEquals(1, publishedSnapshots.size)

            // Advance to frame 1 -> emits exactly 1 coalesced snapshot containing all 50 messages.
            frameGate.releaseNextFrame()
            runCurrent()
            assertEquals(2, publishedSnapshots.size)
            assertTrue(publishedSnapshots.last().visibleText.contains("msg-50"))

            // Another burst in frame 1 stays coalesced until frame 2 tick.
            for (i in 51..100) {
                transport.emitOutput("tab-frame", "msg-$i\r\n")
                runCurrent()
            }
            assertEquals(2, publishedSnapshots.size)

            frameGate.releaseNextFrame()
            runCurrent()
            assertEquals(3, publishedSnapshots.size)
            assertTrue(publishedSnapshots.last().visibleText.contains("msg-100"))

            collectorJob.cancel()
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun isolatedKeystrokeEcho_isPublishedImmediatelyWithinZeroBatchDelay() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)
        try {
            val frameGate = ManualFrameScheduler()
            val transport = BurstTransport()
            val repo = FakeWorkspaceTreeRepository()
            val registry = TerminalBufferRegistry(
                defaultScope = CoroutineScope(testDispatcher),
                frameScheduler = frameGate,
            )
            val vm = TerminalViewModel(transport, repo, registry)
            val tabId = vm.openHostSshTab(com.onyxlens.helix.core.model.TermixHost(id = 1L, name = "core"))
            runCurrent()

            // Emit an isolated keystroke echo while idle and BEFORE any frame tick occurs.
            transport.emitOutput(tabId, "a")
            runCurrent()

            // Must already be visible in both registry snapshot and ViewModel UI state without waiting for frameGate.
            assertEquals("a", registry.snapshots.value[tabId]?.visibleText)
            assertEquals("a", vm.uiState.value.activeSnapshot?.visibleText)
            assertEquals("a ", vm.uiState.value.activeRenderedSnapshot?.text)
            assertNotEquals(0, frameGate.waitingCount.get())

            // Release the cooldown frame tick so test completes cleanly.
            frameGate.releaseAll()
            advanceUntilIdle()
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun scrollbackWrap_earlierPublishedSnapshotRemainsImmutableAndIntact() {
        val buffer = Vt100ScreenBuffer(initialCols = 40, initialRows = 4, maxScrollbackLines = 8)
        for (i in 0 until 12) {
            buffer.writeWithoutPublishing("snap1-line-$i\r\n")
        }
        buffer.publishSnapshot()
        val snap1 = buffer.snapshot.value
        assertEquals(8, snap1.scrollback.size)
        val expectedTexts = snap1.scrollback.map { it.text }
        val expectedRendered = buildTerminalAnnotatedString(
            snapshot = snap1,
            isAlternateScreen = false,
            showCursor = false,
        ).text

        // Scroll well past maxScrollbackLines (multiple full wraps) while publishing intermittently.
        for (i in 12 until 60) {
            buffer.writeWithoutPublishing("later-line-$i\r\n")
            if (i % 5 == 0) {
                buffer.publishSnapshot()
            }
        }
        buffer.publishSnapshot()

        assertEquals(expectedTexts, snap1.scrollback.map { it.text })
        assertEquals(
            expectedRendered,
            buildTerminalAnnotatedString(
                snapshot = snap1,
                isAlternateScreen = false,
                showCursor = false,
            ).text,
        )
    }

    @Test
    fun transportClosingWithQueuedFrames_drainsOutputInOrderBeforeDisconnected() = runBlocking {
        val harness = createFakeSocketHarness()
        val observed = CopyOnWriteArrayList<TerminalEvent>()
        val disconnectedLatch = CountDownLatch(1)
        val collectJob = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
            harness.transport.events.collect { event ->
                observed.add(event)
                if (event is TerminalEvent.StateChanged &&
                    event.state == TerminalConnectionState.Disconnected
                ) {
                    disconnectedLatch.countDown()
                }
            }
        }

        harness.transport.connect(sshConfig("tab-close"))
        val ws = harness.sockets.single()

        // Pause parse worker so queued frames are still pending when onClosing fires.
        harness.gatedDispatcher.pause()
        ws.listener.onMessage(ws, """{"type":"output","data":"queued-1\r\n"}""")
        ws.listener.onMessage(ws, """{"type":"output","data":"queued-2\r\n"}""")
        ws.listener.onMessage(ws, """{"type":"output","data":"queued-3\r\n"}""".toByteArray().toByteString())
        ws.listener.onClosing(ws, 1000, "bye")
        ws.listener.onClosed(ws, 1000, "bye")

        harness.gatedDispatcher.resume()
        assertTrue(disconnectedLatch.await(3, TimeUnit.SECONDS))

        val outputs = observed.filterIsInstance<TerminalEvent.Output>().map { it.data }
        assertEquals(listOf("queued-1\r\n", "queued-2\r\n", "queued-3\r\n"), outputs)
        val lastOutputIdx = observed.indexOfLast { it is TerminalEvent.Output }
        val disconnectedIdx = observed.indexOfFirst {
            it is TerminalEvent.StateChanged && it.state == TerminalConnectionState.Disconnected
        }
        assertTrue(
            "Expected Disconnected after all queued outputs, observed=$observed",
            lastOutputIdx in 0 until disconnectedIdx,
        )

        collectJob.cancel()
        harness.close()
    }

    @Test
    fun transportFailureWithQueuedFrames_drainsOutputInOrderBeforeErrorAndReconnect() = runBlocking {
        val harness = createFakeSocketHarness()
        val observed = CopyOnWriteArrayList<TerminalEvent>()
        val reconnectingLatch = CountDownLatch(1)
        val collectJob = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
            harness.transport.events.collect { event ->
                observed.add(event)
                if (event is TerminalEvent.StateChanged &&
                    event.state == TerminalConnectionState.Reconnecting
                ) {
                    reconnectingLatch.countDown()
                }
            }
        }

        harness.transport.connect(sshConfig("tab-fail"))
        val ws = harness.sockets.single()

        harness.gatedDispatcher.pause()
        ws.listener.onMessage(ws, """{"type":"output","data":"before-fail-1\r\n"}""")
        ws.listener.onMessage(ws, """{"type":"output","data":"before-fail-2\r\n"}""")
        ws.listener.onFailure(ws, RuntimeException("boom"), null)

        harness.gatedDispatcher.resume()
        assertTrue(reconnectingLatch.await(3, TimeUnit.SECONDS))

        val outputs = observed.filterIsInstance<TerminalEvent.Output>().map { it.data }
        val reason = "\r\n[Helix] The connection to Termix failed\r\n"
        assertEquals(listOf("before-fail-1\r\n", "before-fail-2\r\n", reason), outputs)
        val lastOutputIdx = observed.indexOfLast { it is TerminalEvent.Output }
        val errorIdx = observed.indexOfFirst { it is TerminalEvent.Error }
        val reconnectingIdx = observed.indexOfFirst {
            it is TerminalEvent.StateChanged && it.state == TerminalConnectionState.Reconnecting
        }
        assertTrue(
            "Expected Error and Reconnecting after queued outputs, observed=$observed",
            lastOutputIdx in 0 until errorIdx && errorIdx < reconnectingIdx,
        )

        collectJob.cancel()
        harness.close()
    }

    @Test
    fun reconnectOnSameTab_doesNotLeakOldSocketQueuedFrames() = runBlocking {
        val harness = createFakeSocketHarness()
        val observed = CopyOnWriteArrayList<TerminalEvent>()
        val firstOutputLatch = CountDownLatch(1)
        val secondOutputLatch = CountDownLatch(1)
        val collectJob = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
            harness.transport.events.collect { event ->
                observed.add(event)
                if (event is TerminalEvent.Output) {
                    if (event.data == "NEW-1\r\n") firstOutputLatch.countDown()
                    if (event.data == "NEW-2\r\n") secondOutputLatch.countDown()
                }
            }
        }

        val config = sshConfig("tab-reconn")
        harness.transport.connect(config)
        val ws1 = harness.sockets[0]

        // Case 1: active socket with queued frames is superseded by connect().
        harness.gatedDispatcher.pause()
        ws1.listener.onMessage(ws1, """{"type":"output","data":"OLD-ACTIVE\r\n"}""")
        harness.transport.connect(config)
        val ws2 = harness.sockets[1]
        ws2.listener.onOpen(ws2, okResponse(ws2))
        ws2.listener.onMessage(ws2, """{"type":"output","data":"NEW-1\r\n"}""")
        harness.gatedDispatcher.resume()
        assertTrue(firstOutputLatch.await(3, TimeUnit.SECONDS))

        // Case 2: socket closes with queued frames and reconnects before draining.
        harness.gatedDispatcher.pause()
        ws2.listener.onMessage(ws2, """{"type":"output","data":"OLD-CLOSING\r\n"}""")
        ws2.listener.onClosing(ws2, 1000, "closing-old")
        harness.transport.connect(config)
        val ws3 = harness.sockets[2]
        ws3.listener.onOpen(ws3, okResponse(ws3))
        ws3.listener.onMessage(ws3, """{"type":"output","data":"NEW-2\r\n"}""")
        harness.gatedDispatcher.resume()
        assertTrue(secondOutputLatch.await(3, TimeUnit.SECONDS))

        val outputs = observed.filterIsInstance<TerminalEvent.Output>().map { it.data }
        assertEquals(listOf("NEW-1\r\n", "NEW-2\r\n"), outputs)
        assertFalse(
            "Old socket Disconnected must not fire after new session connected",
            observed.any {
                it is TerminalEvent.StateChanged && it.state == TerminalConnectionState.Disconnected
            },
        )

        collectJob.cancel()
        harness.close()
    }

    @Test
    fun malformedJsonFrames_doNotKillParseWorker_subsequentOutputAndCloseStillArrive() = runBlocking {
        val harness = createFakeSocketHarness()
        val observed = CopyOnWriteArrayList<TerminalEvent>()
        val recoveredOutputLatch = CountDownLatch(1)
        val disconnectedLatch = CountDownLatch(1)
        val collectJob = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
            harness.transport.events.collect { event ->
                observed.add(event)
                if (event is TerminalEvent.Output && event.data == "recovered\r\n") {
                    recoveredOutputLatch.countDown()
                }
                if (event is TerminalEvent.StateChanged &&
                    event.state == TerminalConnectionState.Disconnected
                ) {
                    disconnectedLatch.countDown()
                }
            }
        }

        harness.transport.connect(sshConfig("tab-malformed"))
        val ws = harness.sockets.single()

        val objectTypeFrame = """{"type":{}}"""
        val arrayErrorFrame = """{"type":"error","data":["bad"],"error":["bad"]}"""
        val arrayOutputDataFrame = """{"type":"output","data":{"data":["bad"]}}"""
        ws.listener.onMessage(ws, objectTypeFrame)
        ws.listener.onMessage(ws, arrayErrorFrame)
        ws.listener.onMessage(ws, arrayOutputDataFrame)
        ws.listener.onMessage(ws, """{"type":"output","data":"recovered\r\n"}""")
        ws.listener.onClosing(ws, 1000, "bye")
        ws.listener.onClosed(ws, 1000, "bye")

        assertTrue(
            "Expected later output after malformed frames; observed=$observed",
            recoveredOutputLatch.await(3, TimeUnit.SECONDS),
        )
        assertTrue(
            "Expected Disconnected after close; observed=$observed",
            disconnectedLatch.await(3, TimeUnit.SECONDS),
        )

        val outputs = observed.filterIsInstance<TerminalEvent.Output>().map { it.data }
        assertEquals(
            listOf(objectTypeFrame, arrayErrorFrame, arrayOutputDataFrame, "recovered\r\n"),
            outputs,
        )
        val lastOutputIdx = observed.indexOfLast { it is TerminalEvent.Output }
        val disconnectedIdx = observed.indexOfFirst {
            it is TerminalEvent.StateChanged && it.state == TerminalConnectionState.Disconnected
        }
        assertTrue(
            "Expected Disconnected after all outputs; observed=$observed",
            lastOutputIdx in 0 until disconnectedIdx,
        )

        collectJob.cancel()
        harness.close()
    }

    private class FakeSocketHarness(
        val sockets: CopyOnWriteArrayList<FakeSocket>,
        val gatedDispatcher: GatedDefaultDispatcher,
        val transport: TermixWebSocketTerminalTransport,
        private val scope: CoroutineScope,
    ) {
        suspend fun close() {
            transport.disconnectAll()
            scope.cancel()
        }
    }

    private fun createFakeSocketHarness(): FakeSocketHarness {
        val sockets = CopyOnWriteArrayList<FakeSocket>()
        val factory = WebSocket.Factory { request, listener ->
            FakeSocket(request, listener).also { sockets.add(it) }
        }
        val gatedDispatcher = GatedDefaultDispatcher()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val transport = TermixWebSocketTerminalTransport(
            client = factory,
            termixApi = fakeWsTicketApi(),
            baseUrlProvider = { "https://termix.test" },
            scope = scope,
            eventDispatcher = gatedDispatcher,
        )
        return FakeSocketHarness(sockets, gatedDispatcher, transport, scope)
    }

    private fun sshConfig(tabId: String) = TerminalSessionConfig(
        tabId = tabId,
        target = TerminalTarget.SshHost(hostId = 1, hostName = "core"),
    )

    private fun fakeWsTicketApi(): TermixApi =
        Proxy.newProxyInstance(
            TermixApi::class.java.classLoader,
            arrayOf(TermixApi::class.java),
        ) { _, method, _ ->
            if (method.name == "createWsTicket") WsTicket(ticket = "t1")
            else throw UnsupportedOperationException(method.name)
        } as TermixApi

    private fun okResponse(socket: FakeSocket): Response =
        Response.Builder()
            .request(socket.request())
            .protocol(Protocol.HTTP_1_1)
            .code(101)
            .message("Switching")
            .build()

    private class GatedDefaultDispatcher : CoroutineDispatcher() {
        private val paused = AtomicBoolean(false)
        private val pending = ConcurrentLinkedQueue<Pair<kotlin.coroutines.CoroutineContext, Runnable>>()

        fun pause() {
            paused.set(true)
        }

        fun resume() {
            paused.set(false)
            while (true) {
                val next = pending.poll() ?: break
                Dispatchers.Default.dispatch(next.first, next.second)
            }
        }

        override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
            if (paused.get()) {
                pending.add(context to block)
                if (!paused.get()) {
                    while (true) {
                        val next = pending.poll() ?: break
                        Dispatchers.Default.dispatch(next.first, next.second)
                    }
                }
            } else {
                Dispatchers.Default.dispatch(context, block)
            }
        }
    }

    private fun assertSnapshotsEqual(expected: TerminalScreenSnapshot, actual: TerminalScreenSnapshot) {
        assertEquals(expected.cols, actual.cols)
        assertEquals(expected.rows, actual.rows)
        assertEquals(expected.cursorRow, actual.cursorRow)
        assertEquals(expected.cursorCol, actual.cursorCol)
        assertEquals(expected.isAlternateScreen, actual.isAlternateScreen)
        assertEquals(expected.title, actual.title)
        assertEquals(expected.bracketedPasteMode, actual.bracketedPasteMode)
        assertEquals(expected.visibleText, actual.visibleText)
        assertEquals(expected.scrollback, actual.scrollback)
        assertEquals(expected.lines, actual.lines)
    }

    private class ManualFrameScheduler : TerminalFrameScheduler {
        private val waiters = ArrayDeque<CompletableDeferred<Unit>>()
        val waitingCount = AtomicInteger(0)

        override suspend fun awaitNextFrame() {
            val deferred = CompletableDeferred<Unit>()
            synchronized(waiters) {
                waiters.addLast(deferred)
                waitingCount.incrementAndGet()
            }
            deferred.await()
        }

        fun releaseNextFrame() {
            val next = synchronized(waiters) { waiters.removeFirstOrNull() }
            next?.complete(Unit)
        }

        fun releaseAll() {
            while (true) {
                val next = synchronized(waiters) { waiters.removeFirstOrNull() } ?: break
                next.complete(Unit)
            }
        }
    }

    private class BurstTransport : TerminalTransport {
        private val _events = MutableSharedFlow<TerminalEvent>(
            replay = 0,
            extraBufferCapacity = 4096,
            onBufferOverflow = BufferOverflow.SUSPEND,
        )
        override val events: Flow<TerminalEvent> = _events.asSharedFlow()

        suspend fun emitOutput(tabId: String, data: String) {
            _events.emit(TerminalEvent.Output(tabId, data))
        }

        override suspend fun connect(config: TerminalSessionConfig) {
            _events.emit(TerminalEvent.StateChanged(config.tabId, TerminalConnectionState.Connected))
        }

        override suspend fun sendInput(tabId: String, data: String) = Unit
        override suspend fun resize(tabId: String, cols: Int, rows: Int) = Unit
        override suspend fun attachTmux(tabId: String, session: String) = Unit
        override suspend fun detachTmux(tabId: String) = Unit
        override suspend fun disconnect(tabId: String) = Unit
    }

    private class FakeSocket(
        private val request: Request,
        val listener: WebSocketListener,
    ) : WebSocket {
        override fun request(): Request = request
        override fun queueSize(): Long = 0L
        override fun send(text: String): Boolean = true
        override fun send(bytes: ByteString): Boolean = true
        override fun close(code: Int, reason: String?): Boolean = true
        override fun cancel() = Unit
    }

    private companion object {
        const val FRAME_MS = 16L
    }
}
