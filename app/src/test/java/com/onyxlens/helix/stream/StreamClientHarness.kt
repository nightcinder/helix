package com.onyxlens.helix.stream

import android.view.Surface
import com.onyxlens.helix.auth.InMemoryCryptoStore
import com.onyxlens.helix.core.model.StreamCodec
import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.StreamResolution
import com.onyxlens.helix.core.model.StreamTelemetry
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.stream.nv.NvGateway
import com.onyxlens.helix.stream.nv.NvIdentityStore
import com.onyxlens.helix.stream.nv.NvLaunch
import com.onyxlens.helix.stream.nv.PairResult
import com.onyxlens.helix.stream.nv.PairingCheck
import com.onyxlens.helix.tailnet.TailnetAccess
import com.onyxlens.helix.tailnet.TailnetNode
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher

/** Native event ids as emitted by helix_moonlight_jni.cpp. */
internal const val EV_STAGE_STARTING = 1
internal const val EV_STAGE_FAILED = 3
internal const val EV_STARTED = 4
internal const val EV_TERMINATED = 5
internal const val EV_START_RESULT = 6

/** The JNI bridge without the native code: [emit] is what the engine would report. */
internal class FakeBridge : MoonlightNativeBridge() {
    var startOk = true
    var startParams: NativeStartParams? = null
    var startSurface: Surface? = null
    var duringStart: () -> Unit = {}
    val surfaceCalls = mutableListOf<Surface?>()
    var stopCount = 0
    var fakeStats: StreamTelemetry? = null
    val inputs = mutableListOf<String>()

    /** Counts the sessions that were started while another one was still there. */
    var overlaps = 0
    private var running = false

    override fun launchQueryParameters() = "&extra=1"

    override fun start(params: NativeStartParams, surface: Surface?): Boolean {
        if (running) overlaps++
        running = startOk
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
        running = false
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

internal class FakeTailnet : TailnetAccess {
    var prepareError: IOException? = null
    var prepCount = 0
    val quietCalls = mutableListOf<Boolean>()
    var failPort: Int? = null
    val bound = linkedSetOf<Pair<String, Int>>()

    override suspend fun prepareStream(quiet: Boolean) {
        prepCount++
        quietCalls += quiet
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

internal class FakeGateway : NvGateway {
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

    /** Holds every launch until it is completed; a PC that hangs. */
    var launchGate: CompletableDeferred<Unit>? = null
    var launchConfig: StreamConfig? = null

    /** The app that the PC opens, when it is not the one that was asked for. */
    var opens: String? = null

    /** The settings of every launch that was asked for, also of those that failed. */
    val launchedWith = mutableListOf<StreamConfig>()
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
        launchedWith += config
        launchGate?.await()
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
            appTitle = opens ?: config.appTitle,
            resumed = false,
        )
    }

    override suspend fun unpair(host: String) {
        unpairedHosts += host
        unpairError?.let { throw it }
    }
}

/** A stream client between a fake PC, a fake Tailscale node and a fake native engine. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class Harness(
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
