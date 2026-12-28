package com.onyxlens.helix.house

import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BridgeHouseSourceTest {

    private lateinit var server: MockWebServer
    private lateinit var scope: CoroutineScope
    private lateinit var client: OkHttpClient
    private val serverSockets = CopyOnWriteArrayList<WebSocket>()
    private val wsOpenLatches = CopyOnWriteArrayList<CountDownLatch>()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        scope = CoroutineScope(SupervisorJob())
        client = OkHttpClient.Builder().build()
        serverSockets.clear()
        wsOpenLatches.clear()
    }

    @After
    fun tearDown() {
        scope.cancel()
        server.shutdown()
        client.dispatcher.executorService.shutdown()
    }

    private fun wsResponse(onOpen: ((WebSocket) -> Unit)? = null): MockResponse {
        val latch = CountDownLatch(1)
        wsOpenLatches += latch
        return MockResponse().withWebSocketUpgrade(
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    serverSockets += webSocket
                    latch.countDown()
                    onOpen?.invoke(webSocket)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, null)
                }
            },
        )
    }

    private fun snapshotJson(level: Int = 40, updatedAtMs: Long = 1_700_000_000_000L): String = """
        {
          "type": "snapshot",
          "updatedAtMs": $updatedAtMs,
          "rooms": [
            {
              "id": "studio",
              "name": "Studio",
              "wholeHouse": false,
              "control": {"type": "held", "by": "switch", "until": "11:00 PM"},
              "tiles": [
                {"type": "level", "id": "lamp", "name": "Lamp", "percent": $level, "kind": "warm_lamp", "dimmable": true, "answers": true},
                {"type": "stepper", "id": "heat", "name": "Heat", "number": 68, "min": 55, "max": 85, "step": 1, "unit": "°"},
                {"type": "door", "id": "door", "name": "Door", "kind": "lock", "shut": true, "warning": false},
                {"type": "page", "id": "vac", "name": "Vacuum", "note": "Docked", "cameras": [], "hasWebPage": true},
                {"type": "page", "id": "cam", "name": "Cameras", "cameras": []},
                {"type": "future_widget", "id": "x", "name": "Ignored"}
              ]
            }
          ]
        }
    """.trimIndent()

    private fun makeSource(
        signedIn: MutableStateFlow<Boolean>,
        baseUrl: String = server.url("/").toString(),
        allowCleartext: Boolean = true,
        delays: List<Long> = listOf(50L, 100L),
    ) = BridgeHouseSource(
        baseUrl = baseUrl,
        client = client,
        signedIn = signedIn,
        scope = scope,
        clock = { 42L },
        reconnectDelaysMs = delays,
        allowCleartextForTests = allowCleartext,
    )

    @Test
    fun cleartextBaseUrl_isRejectedUnlessAllowedForLoopbackTests() = runBlocking {
        val signedIn = MutableStateFlow(true)
        val source = makeSource(signedIn, baseUrl = "http://house.example.com", allowCleartext = false)
        assertEquals(HouseState.Unreachable(null), source.state.value)
        val failed = runCatching { source.set("lamp", HouseValue.Level(10)) }
        assertTrue(failed.exceptionOrNull() is IOException)
    }

    @Test
    fun wsSnapshot_liveUpdates_dropToUnreachable_andReconnect() = runBlocking {
        server.enqueue(wsResponse { ws -> ws.send(snapshotJson(level = 40, updatedAtMs = 100L)) })
        server.enqueue(wsResponse { ws -> ws.send(snapshotJson(level = 75, updatedAtMs = 200L)) })

        val signedIn = MutableStateFlow(true)
        val source = makeSource(signedIn)

        val live1 = withTimeout(5_000) { source.state.first { it is HouseState.Live } as HouseState.Live }
        assertEquals(1, live1.rooms.size)
        val studio = live1.rooms.first()
        assertEquals(RoomControl.Held("switch", "11:00 PM"), studio.control)
        assertEquals(5, studio.tiles.size) // unknown tile type skipped
        val vacPage = studio.tiles.first { it.id == "vac" } as HouseTile.Page
        val camPage = studio.tiles.first { it.id == "cam" } as HouseTile.Page
        assertTrue(vacPage.hasWebPage)
        assertTrue(!camPage.hasWebPage)
        assertEquals(HouseValue.Level(40), studio.tiles.first { it.id == "lamp" }.value)

        val started = kotlinx.coroutines.CompletableDeferred<Unit>()
        val pageVarDeferred = kotlinx.coroutines.CompletableDeferred<HousePageVariable>()
        val collector = launch {
            val shared = source.pageVariables as SharedFlow<HousePageVariable>
            pageVarDeferred.complete(shared.onSubscription { started.complete(Unit) }.first())
        }
        withTimeout(5_000) { started.await() }
        serverSockets[0].send("""{"type":"page_var","pageId":"vac","var":"UI_STATE","value":"{\"seq\":2}"}""")
        assertEquals(
            HousePageVariable("vac", "UI_STATE", """{"seq":2}"""),
            withTimeout(5_000) { pageVarDeferred.await() },
        )
        collector.cancel()

        // Drop socket: must transition to Unreachable with lastUpdateMs = 100L (never keep stale Live).
        serverSockets[0].close(1001, "drop")
        val down = withTimeout(5_000) { source.state.first { it is HouseState.Unreachable } as HouseState.Unreachable }
        assertEquals(100L, down.lastUpdateMs)

        // Automatic reconnect restores Live with the new value.
        val live2 = withTimeout(5_000) { source.state.first { it is HouseState.Live } as HouseState.Live }
        assertEquals(HouseValue.Level(75), live2.rooms.first().tiles.first { it.id == "lamp" }.value)
    }

    @Test
    fun unreachableMessage_andSignOut_clearLiveState() = runBlocking {
        server.enqueue(wsResponse { ws -> ws.send(snapshotJson(level = 55, updatedAtMs = 300L)) })
        val signedIn = MutableStateFlow(true)
        val source = makeSource(signedIn, delays = listOf(10_000L))

        withTimeout(5_000) { source.state.first { it is HouseState.Live } }
        serverSockets[0].send("""{"type":"unreachable"}""")
        val down = withTimeout(5_000) { source.state.first { it is HouseState.Unreachable } as HouseState.Unreachable }
        assertEquals(300L, down.lastUpdateMs)

        signedIn.value = false
        val signedOut = withTimeout(5_000) { source.state.first { it is HouseState.Connecting } }
        assertEquals(HouseState.Connecting, signedOut)
    }

    @Test
    fun staleSocketCallbacks_areIgnoredAfterReconnect() = runBlocking {
        server.enqueue(wsResponse { ws -> ws.send(snapshotJson(level = 10, updatedAtMs = 1L)) })
        server.enqueue(wsResponse { ws -> ws.send(snapshotJson(level = 90, updatedAtMs = 2L)) })

        val signedIn = MutableStateFlow(true)
        val source = makeSource(signedIn, delays = listOf(10_000L))
        withTimeout(5_000) { source.state.first { it is HouseState.Live } }

        val oldSocket = serverSockets[0]
        source.reconnect()
        assertTrue(wsOpenLatches[1].await(5, TimeUnit.SECONDS))
        val live2 = withTimeout(5_000) {
            source.state.first { it is HouseState.Live && (it.rooms[0].tiles[0].value == HouseValue.Level(90)) }
        }
        assertTrue(live2 is HouseState.Live)

        oldSocket.send(snapshotJson(level = 1, updatedAtMs = 999L))
        oldSocket.close(1000, "old")
        Thread.sleep(150)
        val current = source.state.value as HouseState.Live
        assertEquals(HouseValue.Level(90), current.rooms[0].tiles[0].value)
    }

    @Test
    fun set_loadPage_andSendPageCommand_encodeExpectedRequests() = runBlocking {
        val signedIn = MutableStateFlow(false)
        val source = makeSource(signedIn)

        fun okJson(body: String = """{"ok":true}""") =
            MockResponse().setResponseCode(200).addHeader("Content-Type", "application/json").setBody(body)

        server.enqueue(okJson())
        source.set("lamp", HouseValue.Level(65))
        val req1 = server.takeRequest(2, TimeUnit.SECONDS)!!
        assertEquals("/house/tiles/lamp", req1.path)
        assertEquals("""{"type":"level","percent":65}""", req1.body.readUtf8())

        server.enqueue(okJson())
        source.set("heat", HouseValue.Number(70))
        assertEquals("""{"type":"number","number":70}""", server.takeRequest(2, TimeUnit.SECONDS)!!.body.readUtf8())

        server.enqueue(okJson())
        source.set("door", HouseValue.Shut(false))
        assertEquals("""{"type":"shut","shut":false}""", server.takeRequest(2, TimeUnit.SECONDS)!!.body.readUtf8())

        server.enqueue(okJson())
        source.set("studio", HouseValue.Automatic)
        assertEquals("""{"type":"automatic"}""", server.takeRequest(2, TimeUnit.SECONDS)!!.body.readUtf8())

        server.enqueue(MockResponse().setResponseCode(500).setBody("""{"error":"boom"}"""))
        assertTrue(runCatching { source.set("lamp", HouseValue.Level(10)) }.exceptionOrNull() is IOException)
        assertEquals("/house/tiles/lamp", server.takeRequest(2, TimeUnit.SECONDS)!!.path)

        server.enqueue(
            okJson("""{"id":"vac","html":"<html><head></head></html>","variables":{"UI_STATE":"{}"}}"""),
        )
        val doc = source.loadPage("vac")
        assertEquals("/house/pages/vac", server.takeRequest(2, TimeUnit.SECONDS)!!.path)
        assertEquals(HousePageDocument("vac", "<html><head></head></html>", mapOf("UI_STATE" to "{}")), doc)

        server.enqueue(okJson())
        source.sendPageCommand("vac", "UI_REFRESH")
        val cmdReq = server.takeRequest(2, TimeUnit.SECONDS)!!
        assertEquals("/house/pages/vac/command", cmdReq.path)
        assertEquals("""{"command":"UI_REFRESH"}""", cmdReq.body.readUtf8())

        // Reject 200 OK HTML and 200 OK JSON without {"ok": true}
        server.enqueue(
            MockResponse().setResponseCode(200).addHeader("Content-Type", "text/html").setBody("<html>login</html>"),
        )
        assertTrue(runCatching { source.set("lamp", HouseValue.Level(20)) }.exceptionOrNull() is IOException)
        server.enqueue(okJson("""{"ok":false}"""))
        assertTrue(runCatching { source.sendPageCommand("vac", "UI_REFRESH") }.exceptionOrNull() is IOException)
        server.enqueue(okJson("""{}"""))
        assertTrue(runCatching { source.set("lamp", HouseValue.Level(20)) }.exceptionOrNull() is IOException)
        assertNull(source.state.value as? HouseState.Live)
    }

    @Test
    fun malformedWsPayloads_doNotCrashSocketListener() = runBlocking {
        server.enqueue(
            wsResponse { ws ->
                ws.send("""{"type":[]}""")
                ws.send("""{"type":"snapshot","rooms":{}}""")
                ws.send(snapshotJson(level = 33, updatedAtMs = 500L))
            },
        )
        val signedIn = MutableStateFlow(true)
        val source = makeSource(signedIn, delays = listOf(10_000L))
        val live = withTimeout(5_000) { source.state.first { it is HouseState.Live } as HouseState.Live }
        assertEquals(HouseValue.Level(33), live.rooms.first().tiles.first { it.id == "lamp" }.value)
    }

    @Test
    fun invalidPathSegments_areRejectedBeforeRequestingBridge() = runBlocking {
        val source = makeSource(MutableStateFlow(false))
        for (bad in listOf("", " ", ".", "..", "a/b", "a\\b")) {
            assertTrue(runCatching { source.set(bad, HouseValue.Level(10)) }.exceptionOrNull() is IOException)
            assertTrue(runCatching { source.loadPage(bad) }.exceptionOrNull() is IOException)
            assertTrue(runCatching { source.sendPageCommand(bad, "UI_REFRESH") }.exceptionOrNull() is IOException)
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun pageVariablesBuffer_dropsOldestWhenFull() = runBlocking {
        server.enqueue(wsResponse())
        val signedIn = MutableStateFlow(true)
        val source = makeSource(signedIn, delays = listOf(10_000L))
        val liveSub = kotlinx.coroutines.CompletableDeferred<Unit>()
        val firstReceived = kotlinx.coroutines.CompletableDeferred<Unit>()
        val liveGate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val liveReceived = CopyOnWriteArrayList<String>()
        val liveCollector = launch {
            val shared = source.pageVariables as SharedFlow<HousePageVariable>
            shared.onSubscription { liveSub.complete(Unit) }.collect {
                liveReceived += it.value
                if (it.value == "0") firstReceived.complete(Unit)
                liveGate.await()
            }
        }
        try {
            assertTrue(wsOpenLatches[0].await(5, TimeUnit.SECONDS))
            val ws = serverSockets[0]
            withTimeout(5_000) { liveSub.await() }
            ws.send("""{"type":"page_var","pageId":"vac","var":"SEQ","value":"0"}""")
            withTimeout(5_000) { firstReceived.await() }
            // Item 0 has been taken; the collector now pauses on liveGate. Items 1..69 hit the 64-slot buffer.
            for (i in 1..69) {
                ws.send("""{"type":"page_var","pageId":"vac","var":"SEQ","value":"$i"}""")
            }
            // Snapshot is sent after all page_var frames; waiting for Live ensures all of them were emitted.
            ws.send(snapshotJson(level = 77, updatedAtMs = 999L))
            val live = withTimeout(5_000) {
                source.state.first { it is HouseState.Live } as HouseState.Live
            }
            assertEquals(HouseValue.Level(77), live.rooms.first().tiles.first { it.id == "lamp" }.value)
            liveGate.complete(Unit)
            // Items 1..5 are dropped, so the collector sees 0 followed by 6..69.
            val expected = listOf("0") + (6..69).map { it.toString() }
            withTimeout(5_000) {
                while (liveReceived.size < expected.size) {
                    kotlinx.coroutines.delay(10)
                }
            }
            assertEquals(expected, liveReceived.toList())
        } finally {
            liveGate.complete(Unit)
            liveCollector.cancel()
        }
    }

    @Test
    fun scopeCancellation_closesActiveWebSocket() = runBlocking {
        val openLatch = CountDownLatch(1)
        val closedLatch = CountDownLatch(1)
        server.enqueue(
            MockResponse().withWebSocketUpgrade(
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        serverSockets += webSocket
                        openLatch.countDown()
                    }

                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        webSocket.close(1000, null)
                        closedLatch.countDown()
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        closedLatch.countDown()
                    }
                },
            ),
        )
        val localScope = CoroutineScope(SupervisorJob())
        BridgeHouseSource(
            baseUrl = server.url("/").toString(),
            client = client,
            signedIn = MutableStateFlow(true),
            scope = localScope,
            allowCleartextForTests = true,
            reconnectDelaysMs = listOf(10_000L),
        )
        assertTrue(openLatch.await(5, TimeUnit.SECONDS))
        localScope.cancel()
        assertTrue(closedLatch.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun redirectToDifferentPort_isRejectedAsOriginMismatch() = runBlocking {
        val other = MockWebServer()
        other.start()
        try {
            other.enqueue(
                MockResponse().setResponseCode(200)
                    .addHeader("Content-Type", "application/json")
                    .setBody("""{"ok":true}"""),
            )
            server.enqueue(
                MockResponse().setResponseCode(302)
                    .setHeader("Location", other.url("/house/tiles/lamp").toString()),
            )
            val source = makeSource(MutableStateFlow(false))
            val res = runCatching { source.set("lamp", HouseValue.Level(20)) }
            assertTrue(res.exceptionOrNull() is IOException)
        } finally {
            other.shutdown()
        }
    }

    @Test
    fun missingTileState_dropsDoorAndStepper_andMarksLevelNotAnswering() = runBlocking {
        val snapshot = """
            {
              "type": "snapshot",
              "updatedAtMs": 123,
              "rooms": [
                {
                  "id": "studio",
                  "name": "Studio",
                  "tiles": [
                    {"type": "level", "id": "lamp", "name": "Lamp", "answers": true},
                    {"type": "stepper", "id": "heat", "name": "Heat", "min": 55, "max": 85},
                    {"type": "door", "id": "door", "name": "Door", "kind": "lock"}
                  ]
                }
              ]
            }
        """.trimIndent()
        server.enqueue(wsResponse { ws -> ws.send(snapshot) })
        val source = makeSource(MutableStateFlow(true), delays = listOf(10_000L))
        val live = withTimeout(5_000) { source.state.first { it is HouseState.Live } as HouseState.Live }
        val tiles = live.rooms.first().tiles
        assertEquals(listOf("lamp"), tiles.map { it.id })
        val lamp = tiles.first() as HouseTile.Level
        assertTrue(!lamp.answers)
    }
}
