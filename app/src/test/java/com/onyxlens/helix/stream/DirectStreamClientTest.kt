package com.onyxlens.helix.stream

import android.view.Surface
import com.onyxlens.helix.auth.InMemoryCryptoStore
import com.onyxlens.helix.core.model.StreamCodec
import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamFailure
import com.onyxlens.helix.core.model.StreamInputEvent
import com.onyxlens.helix.core.model.StreamResolution
import com.onyxlens.helix.core.model.StreamTelemetry
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.stream.nv.NvGateway
import com.onyxlens.helix.stream.nv.NvHttpException
import com.onyxlens.helix.stream.nv.NvIdentityStore
import com.onyxlens.helix.stream.nv.NvLaunch
import com.onyxlens.helix.stream.nv.PairResult
import com.onyxlens.helix.stream.nv.PairingCheck
import com.onyxlens.helix.tailnet.HomeForwardResolution
import com.onyxlens.helix.tailnet.HomeTailnetAccess
import com.onyxlens.helix.tailnet.TAILNET_UNAVAILABLE
import com.onyxlens.helix.tailnet.TailnetAccess
import com.onyxlens.helix.tailnet.TailnetNode
import com.onyxlens.helix.tailnet.TailnetStatus
import com.onyxlens.helix.ui.FakeClipboardBridge
import com.onyxlens.helix.ui.state.StreamViewModel
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import javax.net.ssl.SSLHandshakeException

/** Native direct path state machine with a fake host gateway and a fake JNI bridge (no network, no native code). */
@OptIn(ExperimentalCoroutinesApi::class)
class DirectStreamClientTest {

    private class FakeBridge : MoonlightNativeBridge() {
        var startOk = true
        var startParams: NativeStartParams? = null
        var startSurface: Surface? = null
        var duringStart: () -> Unit = {}
        val surfaceCalls = mutableListOf<Surface?>()
        var stopCount = 0
        var fakeStats: StreamTelemetry? = null
        val inputs = mutableListOf<String>()

        override fun launchQueryParameters() = "&extra=1"

        override fun start(params: NativeStartParams, surface: Surface?): Boolean {
            startParams = params
            startSurface = surface
            duringStart()
            return startOk
        }

        override fun setSurface(surface: Surface?) {
            surfaceCalls += surface
        }

        override fun stop() {
            stopCount++
            super.stop()
        }

        override fun getStats(): StreamTelemetry? = fakeStats

        override fun sendMousePosition(x: Short, y: Short, referenceWidth: Short, referenceHeight: Short) {
            inputs += "pos:$x,$y/$referenceWidth,$referenceHeight"
        }

        override fun sendMouseButton(button: Byte, down: Boolean) {
            inputs += "btn:$button:$down"
        }

        override fun sendHighResScroll(amount: Short) {
            inputs += "scroll:$amount"
        }

        override fun sendHighResHScroll(amount: Short) {
            inputs += "hscroll:$amount"
        }

        fun emit(type: Int, a: Int = 0, b: Int = 0, text: String? = null) = onNativeEvent(type, a, b, text)
    }

    private class FakeTailnet : TailnetAccess {
        var prepareError: IOException? = null
        var prepCount = 0
        var failPort: Int? = null
        val bound = linkedSetOf<Pair<String, Int>>()

        override suspend fun prepareStream() {
            prepCount++
            prepareError?.let { throw it }
        }

        override fun openStreamForward(protocol: String, port: Int) {
            if (port == failPort) throw IOException("Relay failed on $port")
            check(bound.add(protocol to port))
        }

        override fun closeStreamForward(protocol: String, port: Int) {
            check(bound.remove(protocol to port))
        }
    }

    /** A node that nobody has signed in to yet. */
    private class SignedOutTailnet : TailnetAccess, HomeTailnetAccess {
        override val state = MutableStateFlow(TailnetStatus())
        override val hasHomeHost = true
        override val currentHomeForwardPort: Int? = null
        override suspend fun prepareStream(): Unit = throw IOException("Sign in to Tailscale, then try again.")
        override fun openStreamForward(protocol: String, port: Int) = Unit
        override fun closeStreamForward(protocol: String, port: Int) = Unit
        override fun ensureStarted(retryOnError: Boolean) = Unit
        override fun awaitHomeForwardPort(timeoutMs: Long) = HomeForwardResolution.Unavailable("signed out")
        override fun onNetworkChanged() = Unit
    }

    private class FakeGateway : NvGateway {
        var rtspPort = 48010
        var pairing: PairingCheck = PairingCheck.Paired
        var pairResult: PairResult = PairResult.PinWrong
        var pairGate: CompletableDeferred<Unit>? = null
        var pairedPin: String? = null
        val unpairedHosts = mutableListOf<String>()
        var unpairError: IOException? = null
        var launches = 0
        var checkError: Exception? = null
        var launchError: IOException? = null
        var launchConfig: StreamConfig? = null
        var launchQuery: String? = null

        override suspend fun checkPairing(host: String): PairingCheck {
            checkError?.let { throw it }
            return pairing
        }

        override suspend fun pair(host: String, pin: String): PairResult {
            pairedPin = pin
            pairGate?.await()
            return pairResult
        }

        override suspend fun launch(host: String, config: StreamConfig, launchQueryParams: String): NvLaunch {
            launches++
            launchError?.let { throw it }
            launchConfig = config
            launchQuery = launchQueryParams
            return NvLaunch(
                host = host,
                rtspSessionUrl = "rtspenc://$host:$rtspPort",
                appVersion = "7.1.431.-1",
                gfeVersion = "3.23.0.74",
                serverCodecModeSupport = 126092033,
                riKey = ByteArray(16) { it.toByte() },
                riKeyId = 42,
                appTitle = "Desktop",
                resumed = false,
            )
        }

        override suspend fun unpair(host: String) {
            unpairedHosts += host
            unpairError?.let { throw it }
        }
    }

    private class Harness(
        testScope: TestScope,
        val gateway: FakeGateway = FakeGateway(),
        var lan: Boolean = true,
        blankTailnet: Boolean = false,
    ) {
        val dispatcher = UnconfinedTestDispatcher(testScope.testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val bridge = FakeBridge()
        val identities = NvIdentityStore(InMemoryCryptoStore())
        val tailnet = FakeTailnet()
        val remoteGateway = FakeGateway().apply { rtspPort = 48123 }
        val routes = StreamRoutes(
            directGateway = gateway,
            tailnetGateway = remoteGateway,
            tailnet = if (blankTailnet) TailnetNode("", File("."), scope) else tailnet,
            tailnetTarget = TailnetStreamTarget(
                hostIp = "192.0.2.20",
                tailnetHost = if (blankTailnet) "" else "desktop.example.ts.net",
                name = "desktop",
            ),
            directProbe = { host, port -> lan && host == "192.0.2.20" && port == 47989 },
        )
        val client = DualPathMoonlightClient(
            nativeBridge = bridge,
            routes = routes,
            identityStore = identities,
            nativeDispatcher = dispatcher,
            clientScope = scope,
            pinGenerator = { "4821" },
            nativeAvailable = { true },
        )
        val config = StreamConfig(
            hostIp = "192.0.2.20",
            codec = StreamCodec.HEVC,
            resolution = StreamResolution.HD_1080P,
            transportMode = StreamTransportMode.AUTO,
        )

        suspend fun pinHostCertificate() {
            val cert = identities.loadOrCreateIdentity().certificate
            identities.savePinnedServerCert(config.hostIp, cert)
        }

        fun close() = scope.cancel()
    }

    private fun harnessTest(
        gateway: FakeGateway = FakeGateway(),
        body: suspend TestScope.(Harness) -> Unit,
    ) = runTest {
        val h = Harness(this, gateway)
        try {
            body(h)
        } finally {
            h.close() // always stop background polling, or runTest would spin on it after a failed assertion
        }
    }

    // Native event ids as emitted by helix_moonlight_jni.cpp
    private val evStageStarting = 1
    private val evStageFailed = 3
    private val evStarted = 4
    private val evTerminated = 5
    private val evStartResult = 6

    @Test
    fun pairedHost_startsNativeButIsNotConnectedUntilConnectionStartedCallback() = harnessTest { h ->
        h.client.connect(h.config)

        val params = h.bridge.startParams
        assertNotNull(params)
        assertEquals(1, h.gateway.launches)
        assertEquals(0, h.remoteGateway.launches)
        assertEquals(0, h.tailnet.prepCount)
        assertEquals("192.0.2.20", params!!.host)
        assertEquals("rtspenc://192.0.2.20:48010", params.rtspSessionUrl)
        assertEquals(16, params.riKey.size)
        assertEquals(42, params.riKeyId)
        assertEquals(1920, params.width)
        assertEquals(1080, params.height)
        assertEquals("&extra=1", h.gateway.launchQuery)
        assertTrue(params.supportedVideoFormats and MoonlightNativeBridge.VIDEO_FORMAT_H264 != 0)

        // Native engine started, but nothing was established yet: must NOT claim Connected.
        assertEquals(StreamConnectionStatus.Connecting, h.client.state.value.status)
        h.bridge.emit(evStageStarting, 4, text = "RTSP handshake")
        assertEquals("RTSP handshake", h.client.state.value.stage)
        assertEquals(StreamConnectionStatus.Connecting, h.client.state.value.status)

        h.bridge.emit(evStarted)
        assertEquals(StreamConnectionStatus.Connected, h.client.state.value.status)
        assertEquals(StreamTransportMode.DIRECT_UDP, h.client.state.value.activeTransport)

        h.client.disconnect()
        assertEquals(StreamConnectionStatus.Disconnected, h.client.state.value.status)
        assertTrue(h.bridge.stopCount >= 1)
        h.close()
    }

    @Test
    fun offLanLaunchesThroughTailnetAndRebindsOnlySessionPortsOnRestart() = runTest {
        val h = Harness(this, lan = false)
        try {
            repeat(2) {
                h.client.connect(h.config)
                assertEquals(it + 1, h.tailnet.prepCount)
                assertEquals(it + 1, h.remoteGateway.launches)
                assertEquals(0, h.gateway.launches)
                val params = h.bridge.startParams!!
                assertEquals("127.0.0.1", params.host)
                assertEquals("rtspenc://127.0.0.1:48123", params.rtspSessionUrl)
                assertTrue(params.smallRemotePackets)
                h.bridge.emit(8, 48111, text = "audio")
                h.bridge.emit(8, 48112, text = "video")
                h.bridge.emit(8, 48113, text = "control")
                h.bridge.emit(evStarted)
                assertEquals(StreamConnectionStatus.Connected, h.client.state.value.status)
                assertEquals(StreamTransportMode.TAILNET, h.client.state.value.activeTransport)
                assertEquals(
                    setOf("tcp" to 48123, "udp" to 48111, "udp" to 48112, "udp" to 48113),
                    h.tailnet.bound,
                )
                h.bridge.emit(evTerminated)
                assertTrue(h.tailnet.bound.isEmpty())
            }
        } finally {
            h.close()
        }
    }

    @Test
    fun failedUdpRelayCannotReportConnectedAndReleasesRtspPort() = runTest {
        val h = Harness(this, lan = false)
        try {
            h.tailnet.failPort = 48112
            h.client.connect(h.config)
            assertEquals(false, h.bridge.emit(8, 48112, text = "video"))
            h.bridge.emit(evStarted)
            assertEquals(StreamConnectionStatus.Error, h.client.state.value.status)
            assertEquals("Relay failed on 48112", h.client.state.value.errorMessage)
            assertTrue(h.tailnet.bound.isEmpty())
        } finally {
            h.close()
        }
    }

    @Test
    fun offLanWithoutConfiguredHostReportsUnavailableWithoutTouchingEitherGateway() = runTest {
        val h = Harness(this, lan = false, blankTailnet = true)
        try {
            h.client.connect(h.config)
            assertEquals(StreamConnectionStatus.Error, h.client.state.value.status)
            assertEquals(StreamTransportMode.TAILNET, h.client.state.value.activeTransport)
            assertEquals(
                "Off-LAN access is unavailable. This build has no Tailscale host configured.",
                h.client.state.value.errorMessage,
            )
            assertEquals(0, h.gateway.launches)
            assertEquals(0, h.remoteGateway.launches)
            assertNull(h.bridge.startParams)
        } finally {
            h.close()
        }
    }

    /** The relay ends at one PC, so any other picked PC must never reach it: not to pair, launch, list or unpair. */
    @Test
    fun offLanWithAnotherPickedHost_neverReachesTheRelaysHost() = runTest {
        val h = Harness(this, lan = false)
        val other = h.config.copy(hostIp = "192.0.2.40")
        try {
            h.remoteGateway.pairing = PairingCheck.NotPaired
            for (mode in listOf(StreamTransportMode.AUTO, StreamTransportMode.TAILNET)) {
                h.client.connect(other.copy(transportMode = mode))
                assertEquals(StreamConnectionStatus.Error, h.client.state.value.status)
                assertEquals(
                    "Only desktop can stream away from home. At home, check that this PC is on.",
                    h.client.state.value.errorMessage,
                )
                assertNull(h.remoteGateway.pairedPin)
                assertEquals(0, h.remoteGateway.launches)
            }

            assertTrue(runCatching { h.client.discoverApps(other) }.exceptionOrNull() is IOException)
            h.client.forgetPairing(other)
            assertTrue(h.remoteGateway.unpairedHosts.isEmpty())
            // Refused before the node starts, so there is no Tailscale sign-in prompt either.
            assertEquals(0, h.tailnet.prepCount)
        } finally {
            h.close()
        }
    }

    @Test
    fun relayTarget_acceptsOnlyItsOwnPc() {
        val target = TailnetStreamTarget("192.0.2.20", "desktop.example.ts.net")
        assertNull(target.refusal("192.0.2.20"))
        assertNull(target.refusal("Desktop.example.ts.net"))
        assertTrue(target.refusal("192.0.2.40")!!.startsWith("Only 192.0.2.20 can stream"))
        assertTrue(target.copy(hostIp = "").refusal("192.0.2.40")!!.contains("HELIX_STREAM_HOST"))
        assertEquals(TAILNET_UNAVAILABLE, target.copy(tailnetHost = "").refusal("192.0.2.20"))
    }

    @Test
    fun telemetry_comesFromNativeStatsOnly() = harnessTest { h ->
        h.client.connect(h.config)
        assertEquals(0.0, h.client.telemetry.value.fps, 0.0)

        h.bridge.fakeStats = StreamTelemetry(fps = 58.0, bitrateKbps = 19000, rttMs = 3, width = 1920, height = 1080)
        h.bridge.emit(evStarted)
        assertEquals(58.0, h.client.telemetry.value.fps, 0.0)
        assertEquals(3, h.client.telemetry.value.rttMs)

        h.client.disconnect()
        assertEquals(0.0, h.client.telemetry.value.fps, 0.0)
        h.close()
    }

    @Test
    fun stageFailure_surfacesErrorAndNeverConnected() = harnessTest { h ->
        h.client.connect(h.config)

        h.bridge.emit(evStageFailed, 4, -1, "RTSP handshake")
        h.bridge.emit(evStartResult, -1)

        val s = h.client.state.value
        assertEquals(StreamConnectionStatus.Error, s.status)
        assertTrue(s.errorMessage!!.contains("RTSP handshake"))
        h.client.disconnect()
        h.close()
    }

    @Test
    fun hostEndsStreamGracefully_becomesDisconnected_andLossBecomesError() = harnessTest { h ->
        h.client.connect(h.config)
        h.bridge.emit(evStarted)
        h.bridge.emit(evTerminated, 0)
        assertEquals(StreamConnectionStatus.Disconnected, h.client.state.value.status)
        assertEquals(StreamTransportMode.AUTO, h.client.state.value.activeTransport)

        h.client.connect(h.config)
        h.bridge.emit(evStarted)
        h.bridge.emit(evTerminated, -100)
        assertEquals(StreamConnectionStatus.Error, h.client.state.value.status)
        assertTrue(h.client.state.value.errorMessage!!.contains("-100"))
        h.client.disconnect()
        h.close()
    }

    @Test
    fun nativeStartRefused_isAnErrorNotConnected() = harnessTest { h ->
        h.bridge.startOk = false
        h.client.connect(h.config)
        assertEquals(StreamConnectionStatus.Error, h.client.state.value.status)
        h.client.disconnect()
        h.close()
    }

    @Test
    fun hostUnreachable_isError() = harnessTest { h ->
        h.gateway.checkError = java.io.IOException("Failed to connect to /192.0.2.20:47989")
        h.client.connect(h.config)
        assertEquals(StreamConnectionStatus.Error, h.client.state.value.status)
        assertEquals("The PC did not answer.", h.client.state.value.errorMessage)
        assertNull(h.bridge.startParams)
        h.close()
    }

    @Test
    fun aPcThatStopsAfterItsFirstAnswer_isNotCalledUnreachable() = harnessTest { h ->
        val endings = mapOf(
            SocketTimeoutException("timeout") to "The PC stopped answering.",
            SSLHandshakeException("closed") to "The PC did not accept the secure connection.",
        )
        for ((error, words) in endings) {
            h.gateway.launchError = error
            h.client.connect(h.config)
            assertEquals(StreamFailure.NOT_READY, h.client.state.value.failure)
            assertEquals(words, h.client.state.value.errorMessage)
        }
    }

    @Test
    fun unpairedHost_showsPinAndLaunchesOnlyAfterPairingSucceeds() = harnessTest(FakeGateway().apply {
            pairing = PairingCheck.NotPaired
            pairGate = CompletableDeferred()
            pairResult = PairResult.Paired(com.onyxlens.helix.stream.nv.ClientIdentity.generate().certificate)
        }) { h ->
        val gateway = h.gateway
        h.client.connect(h.config)

        assertEquals(StreamConnectionStatus.Pairing, h.client.state.value.status)
        assertEquals("4821", h.client.state.value.pairingPin)
        assertEquals("4821", gateway.pairedPin)
        assertEquals(0, gateway.launches)

        gateway.pairGate!!.complete(Unit)
        assertEquals(1, gateway.launches)
        assertNotNull(h.bridge.startParams)
        assertEquals(StreamConnectionStatus.Connecting, h.client.state.value.status)
        assertNull(h.client.state.value.pairingPin)

        h.client.disconnect()
        h.close()
    }

    @Test
    fun cancelPairing_returnsToNotPairedWithoutLaunching() = harnessTest(FakeGateway().apply {
            pairing = PairingCheck.NotPaired
            pairGate = CompletableDeferred()
        }) { h ->
        val gateway = h.gateway
        h.client.connect(h.config)
        assertEquals(StreamConnectionStatus.Pairing, h.client.state.value.status)

        h.client.cancelPairing()

        assertEquals(StreamConnectionStatus.NotPaired, h.client.state.value.status)
        assertNull(h.client.state.value.pairingPin)
        assertEquals(0, gateway.launches)
        assertNull(h.bridge.startParams)
        h.close()
    }

    @Test
    fun wrongPin_isErrorAndDoesNotLaunch() = harnessTest(FakeGateway().apply {
            pairing = PairingCheck.NotPaired
            pairResult = PairResult.PinWrong
        }) { h ->
        val gateway = h.gateway
        h.client.connect(h.config)
        assertEquals(StreamConnectionStatus.Error, h.client.state.value.status)
        assertEquals(0, gateway.launches)
        h.close()
    }

    @Test
    fun firstSurfaceAttachedDuringNativeStart_isSentAfterStartReturns() = harnessTest { h ->
        val surface = Surface(android.graphics.SurfaceTexture(0))
        h.bridge.duringStart = {
            h.client.attachSurface(surface)
            assertTrue(h.bridge.surfaceCalls.isEmpty())
        }

        h.client.connect(h.config)

        assertEquals(listOf(surface), h.bridge.surfaceCalls)
        h.client.disconnect()
    }

    @Test
    fun surfaceDestroyedDuringNativeStart_isNotPassedToNative() = harnessTest { h ->
        val surface = Surface(android.graphics.SurfaceTexture(0))
        h.client.attachSurface(surface)
        h.bridge.duringStart = { h.client.detachSurface(surface) }

        h.client.connect(h.config)

        assertNotNull(h.bridge.startParams)
        assertNull(h.bridge.startSurface)
        assertTrue(h.bridge.surfaceCalls.isEmpty())
        h.client.disconnect()
    }

    @Test
    fun detachingANonCurrentSurface_doesNotTouchTheStream() = harnessTest { h ->
        h.client.connect(h.config)
        h.bridge.emit(evStarted)
        val windowA = Surface(android.graphics.SurfaceTexture(0))
        val windowB = Surface(android.graphics.SurfaceTexture(1))

        h.client.attachSurface(windowA)
        h.client.attachSurface(windowB) // most recent surface renders
        assertEquals(listOf<Surface?>(windowA, windowB), h.bridge.surfaceCalls)

        h.client.detachSurface(windowA) // not current: ignored
        assertEquals(2, h.bridge.surfaceCalls.size)
        assertEquals(StreamConnectionStatus.Connected, h.client.state.value.status)

        val stopsBefore = h.bridge.stopCount
        h.client.detachSurface(windowB) // current: stream keeps running, frames just dropped
        assertEquals(listOf<Surface?>(windowA, windowB, null), h.bridge.surfaceCalls)
        assertEquals(StreamConnectionStatus.Connected, h.client.state.value.status)
        assertEquals(stopsBefore, h.bridge.stopCount)

        h.client.disconnect()
        h.close()
    }

    @Test
    fun closingTheWindowThatShowsTheStream_givesThePictureBackToTheOneBefore() = harnessTest { h ->
        val panel = Surface(android.graphics.SurfaceTexture(0))
        val detached = Surface(android.graphics.SurfaceTexture(1))
        h.client.attachSurface(panel)
        h.client.connect(h.config)
        h.bridge.emit(evStarted)
        h.client.attachSurface(detached)
        h.client.detachSurface(detached)
        assertEquals(listOf<Surface?>(panel, detached, panel), h.bridge.surfaceCalls)

        h.client.detachSurface()
        assertNull(h.bridge.surfaceCalls.last())
        h.client.disconnect()
    }

    @Test
    fun atHome_aPcThatDoesNotAnswerIsNotLookedForThroughTailscale() = runTest {
        val h = Harness(this, lan = false)
        try {
            h.client.setAtHomeCheck { true }
            h.gateway.checkError = IOException("timeout")
            h.client.connect(h.config)
            assertEquals(StreamFailure.NO_ANSWER, h.client.state.value.failure)
            assertEquals(StreamTransportMode.DIRECT_UDP, h.client.state.value.activeTransport)
            assertEquals(0, h.tailnet.prepCount)

            // Asked again for every start: the device was carried outside.
            h.client.setAtHomeCheck { false }
            h.client.connect(h.config)
            assertEquals(1, h.tailnet.prepCount)
            assertEquals(1, h.remoteGateway.launches)

            // Tailscale chosen in the settings stays what was chosen.
            h.client.setAtHomeCheck { true }
            h.client.connect(h.config.copy(transportMode = StreamTransportMode.TAILNET))
            assertEquals(2, h.remoteGateway.launches)
        } finally {
            h.close()
        }
    }

    @Test
    fun awayFromHome_onlyTheRelaysPcCanStream() = harnessTest { h ->
        assertNull(h.client.awayRefusal(h.config.hostIp))
        assertEquals(
            "Only desktop can stream away from home. At home, check that this PC is on.",
            h.client.awayRefusal("192.0.2.40"),
        )
    }

    @Test
    fun everyFailureSaysWhereItHappened() = runTest {
        val h = Harness(this, lan = false)
        fun failure() = h.client.state.value.failure
        try {
            h.client.connect(h.config.copy(hostIp = "192.0.2.40"))
            assertEquals(StreamFailure.AWAY_FROM_HOME, failure())
            h.tailnet.prepareError = IOException("Could not start the embedded Tailscale node.")
            h.client.connect(h.config)
            assertEquals(StreamFailure.TAILSCALE, failure())

            h.lan = true
            h.gateway.launchError = NvHttpException("Another app is running")
            h.client.connect(h.config)
            assertEquals(StreamFailure.REFUSED, failure())
            h.gateway.launchError = NvHttpException("No display", statusCode = 503)
            h.client.connect(h.config)
            assertEquals(StreamFailure.NOT_READY, failure())
            h.gateway.launchError = null
            h.gateway.checkError = NvHttpException("Host did not accept the paired certificate over HTTPS")
            h.client.connect(h.config)
            assertEquals("the pairing is still there", StreamFailure.NOT_READY, failure())
            assertNull(h.gateway.pairedPin)
            h.gateway.checkError = null
            h.gateway.pairing = PairingCheck.NotPaired
            val pairings = mapOf(
                PairResult.PinWrong to StreamFailure.PIN_REJECTED,
                PairResult.AlreadyInProgress to StreamFailure.PAIRING_BUSY,
                PairResult.Failed("timeout") to StreamFailure.PAIRING_FAILED,
            )
            for ((result, expected) in pairings) {
                h.gateway.pairResult = result
                h.client.connect(h.config)
                assertEquals(expected, failure())
                assertNull(h.client.state.value.pairingPin)
            }

            h.gateway.pairing = PairingCheck.Paired
            h.bridge.startOk = false
            h.client.connect(h.config)
            assertEquals(StreamFailure.ENGINE, failure())
            h.client.disconnect()
            assertNull(failure())
        } finally {
            h.close()
        }
    }

    @Test
    fun answers_asksThePcItselfAndNeverStartsAnything() = runTest {
        val h = Harness(this)
        try {
            assertTrue(h.client.answers(h.config))
            h.lan = false
            h.client.setAtHomeCheck { true }
            assertFalse("at home, and nothing answers", h.client.answers(h.config))
            assertEquals(0, h.tailnet.prepCount)

            h.client.setAtHomeCheck { false }
            assertTrue(h.client.answers(h.config))
            h.remoteGateway.checkError = IOException("timeout")
            assertFalse("the relay is there, the PC is not", h.client.answers(h.config))
            h.remoteGateway.checkError = NvHttpException("not ready")
            assertTrue(h.client.answers(h.config))
            val other = h.config.copy(hostIp = "192.0.2.40")
            assertFalse("it may be off, and then the direct way is closed too", h.client.answers(other))
            val forced = other.copy(transportMode = StreamTransportMode.TAILNET)
            assertTrue("no other way will open up", h.client.answers(forced))
            h.tailnet.prepareError = IOException("Sign in to Tailscale, then try again.")
            assertFalse("Tailscale is not ready, and nobody asked the PC", h.client.answers(h.config))
            assertTrue(h.client.outOfReach(h.config))

            assertEquals(0, h.gateway.launches + h.remoteGateway.launches)
            assertEquals(StreamConnectionStatus.Disconnected, h.client.state.value.status)
        } finally {
            h.close()
        }
    }

    @Test
    fun tailscaleSignIn_handsOverThePageOnlyWhileThereIsOne() = runTest {
        val node = SignedOutTailnet()
        val routes = StreamRoutes(
            directGateway = FakeGateway(),
            tailnetGateway = FakeGateway(),
            tailnet = node,
            tailnetTarget = TailnetStreamTarget("192.0.2.20", "desktop.example.ts.net"),
            directProbe = { _, _ -> false },
        )
        suspend fun refusal() = runCatching { routes.gateway(StreamTransportMode.TAILNET, "192.0.2.20") }
            .exceptionOrNull() as StreamRouteException
        node.state.value = TailnetStatus(loginUrl = "https://login.example.com/a/1")
        assertEquals(StreamFailure.TAILSCALE_SIGN_IN, refusal().failure)
        assertEquals("https://login.example.com/a/1", refusal().loginUrl)
        node.state.value = TailnetStatus()
        assertEquals(StreamFailure.TAILSCALE, refusal().failure)
        assertNull(refusal().loginUrl)
    }

    @Test
    fun lateNativeEventsAfterDisconnect_areIgnored_andStopIsIdempotent() = harnessTest { h ->
        h.client.connect(h.config)
        h.client.disconnect()
        h.client.disconnect()

        h.bridge.emit(evStarted)
        assertEquals(StreamConnectionStatus.Disconnected, h.client.state.value.status)
        h.close()
    }

    @Test
    fun input_isForwardedOnlyWhileConnected() = harnessTest { h ->
        h.client.connect(h.config)
        h.client.sendInput(StreamInputEvent.MousePosition(10, 20, 1000, 500))
        assertTrue(h.bridge.inputs.isEmpty())

        h.bridge.emit(evStarted)
        h.client.sendInput(StreamInputEvent.MousePosition(10, 20, 1000, 500))
        h.client.sendInput(StreamInputEvent.MouseButton(StreamInputEvent.MouseButton.BUTTON_LEFT, true))
        h.client.sendInput(StreamInputEvent.HighResScroll(-120))
        h.client.sendInput(StreamInputEvent.HighResHScroll(120))
        assertEquals(listOf("pos:10,20/1000,500", "btn:1:true", "scroll:-120", "hscroll:120"), h.bridge.inputs)

        h.client.disconnect()
        h.close()
    }

    @Test
    fun forgetWithBlankTailnetHostClearsPairing() = runTest {
        assertForgetWithUnavailableTailnet(Harness(this, lan = false, blankTailnet = true))
    }

    @Test
    fun forgetWhenTailnetNeedsLoginClearsPairing() = runTest {
        val h = Harness(this, lan = false)
        h.tailnet.prepareError = IOException("Sign in to Tailscale, then try again.")
        assertForgetWithUnavailableTailnet(h)
    }

    @Test
    fun forgetWhenTailnetStartFailsClearsPairing() = runTest {
        val h = Harness(this, lan = false)
        h.tailnet.prepareError = IOException("Could not start the embedded Tailscale node.")
        assertForgetWithUnavailableTailnet(h)
    }

    private suspend fun assertForgetWithUnavailableTailnet(h: Harness) {
        try {
            h.pinHostCertificate()
            h.client.connect(h.config)
            assertEquals(StreamConnectionStatus.Error, h.client.state.value.status)
            assertEquals(StreamTransportMode.TAILNET, h.client.state.value.activeTransport)
            assertNotNull(h.identities.pinnedServerCert(h.config.hostIp))

            h.client.forgetPairing(h.config)

            assertNull(h.identities.pinnedServerCert(h.config.hostIp))
            assertEquals(StreamConnectionStatus.NotPaired, h.client.state.value.status)
            assertEquals(StreamTransportMode.AUTO, h.client.state.value.activeTransport)
            assertNull(h.client.state.value.errorMessage)
        } finally {
            h.close()
        }
    }

    @Test
    fun forgetBackOnLanAfterOffLanFailureUsesOnlyDirectGateway() = runTest {
        val h = Harness(this, lan = false)
        try {
            h.pinHostCertificate()
            h.remoteGateway.checkError = IOException("Host unreachable")
            h.client.connect(h.config)
            assertEquals(StreamConnectionStatus.Error, h.client.state.value.status)
            assertEquals(1, h.tailnet.prepCount)

            h.lan = true
            h.client.forgetPairing(h.config)

            assertEquals(listOf(h.config.hostIp), h.gateway.unpairedHosts)
            assertTrue(h.remoteGateway.unpairedHosts.isEmpty())
            assertEquals(1, h.tailnet.prepCount)
            assertNull(h.identities.pinnedServerCert(h.config.hostIp))
            assertEquals(StreamConnectionStatus.NotPaired, h.client.state.value.status)
        } finally {
            h.close()
        }
    }

    @Test
    fun forgetWhenHostUnpairFailsClearsPairing() = runTest {
        val h = Harness(this, lan = false)
        try {
            h.pinHostCertificate()
            h.remoteGateway.unpairError = IOException("Host unreachable")
            h.client.connect(h.config)

            h.client.forgetPairing(h.config)

            assertEquals(listOf(h.config.hostIp), h.remoteGateway.unpairedHosts)
            assertTrue(h.gateway.unpairedHosts.isEmpty())
            assertEquals(StreamConnectionStatus.NotPaired, h.client.state.value.status)
            assertNull(h.identities.pinnedServerCert(h.config.hostIp))
            assertNull(h.client.state.value.errorMessage)
        } finally {
            h.close()
        }
    }

    @Test
    fun forgetPairing_goesBackToNotPaired() = harnessTest { h ->
        h.client.connect(h.config)
        h.client.forgetPairing(h.config)
        assertEquals(StreamConnectionStatus.NotPaired, h.client.state.value.status)
        h.close()
    }

    @Test
    fun forgetPairing_forgetsThePickedPcNotTheLastConnectedOne() = harnessTest { h ->
        Dispatchers.setMain(h.dispatcher)
        try {
            val cert = h.identities.loadOrCreateIdentity().certificate
            val lastHost = "192.0.2.30"
            h.identities.savePinnedServerCert(lastHost, cert)
            h.pinHostCertificate()
            h.client.connect(h.config.copy(hostIp = lastHost, transportMode = StreamTransportMode.DIRECT_UDP))
            h.client.disconnect()

            val viewModel = StreamViewModel(h.client, FakeClipboardBridge())
            viewModel.selectHost(TermixHost(id = 1L, name = "desktop", ip = h.config.hostIp))
            viewModel.requestForgetPairing()
            viewModel.confirmForgetPairing()

            assertEquals(listOf(h.config.hostIp), h.gateway.unpairedHosts)
            assertNull(h.identities.pinnedServerCert(h.config.hostIp))
            assertNotNull(h.identities.pinnedServerCert(lastHost))
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun outOfReach_onlyWhenAwayAndTailscaleEndsAtAnotherPc() = harnessTest { h ->
        val other = h.config.copy(hostIp = "192.0.2.40")
        h.client.setAtHomeCheck { true }
        assertFalse("at home it is only silent", h.client.outOfReach(other))
        h.client.setAtHomeCheck { false }
        assertTrue(h.client.outOfReach(other))
        h.lan = false
        assertFalse("Tailscale ends at this one", h.client.outOfReach(h.config))
        assertFalse(h.client.outOfReach(other.copy(transportMode = StreamTransportMode.DIRECT_UDP)))
    }

    @Test
    fun changedSettings_onlyRestartTheStreamTheyAreAbout() = harnessTest { h ->
        h.client.connect(h.config.copy(appId = 2, appTitle = "Game", start = 1))
        h.bridge.emit(evStarted)
        val other = h.config.copy(hostIp = "192.0.2.40", codec = StreamCodec.AV1)
        h.client.updateConfig(other)
        assertEquals("another window's PC", 1, h.gateway.launches)

        h.client.updateConfig(h.config.copy(codec = StreamCodec.AV1, appId = 1, start = 5))
        assertEquals(2, h.gateway.launches)
        val session = h.client.state.value.session
        assertEquals(h.gateway.launchConfig, session)
        assertEquals(h.config.copy(codec = StreamCodec.AV1, appId = 2, appTitle = "Game", start = 5), session)

        h.client.disconnect()
        assertNull(h.client.state.value.session)
        h.client.updateConfig(h.config)
        assertEquals("nothing starts after the end", 2, h.gateway.launches)
    }
}
