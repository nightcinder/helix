package com.onyxlens.helix.stream

import com.onyxlens.helix.core.model.MAX_RECONNECTS
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamFailure
import com.onyxlens.helix.core.model.StreamResolution
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.stream.nv.NvHttpException
import com.onyxlens.helix.stream.nv.NvNothingRunsException
import com.onyxlens.helix.stream.nv.NvPairingUnknownException
import com.onyxlens.helix.stream.nv.PairingCheck
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A stream that breaks off: it comes back by itself, a few times, and only when nobody ended it. */
@OptIn(ExperimentalCoroutinesApi::class)
class StreamReconnectTest {

    private val noNetwork = -101

    /** Longer than all tries and their waits together. */
    private val allTriesMs = 5 * StreamReconnects.TRY_LIMIT_MS + 15 * StreamReconnects.PAUSE_MS + 1_000

    private val Harness.now: StreamConnectionState get() = client.state.value

    private fun reconnectTest(body: suspend TestScope.(Harness) -> Unit) = runTest {
        val h = Harness(this)
        try {
            body(h)
            assertEquals("never two sessions at the same time", 0, h.bridge.overlaps)
        } finally {
            h.close()
        }
    }

    private suspend fun Harness.stream() {
        client.connect(config)
        bridge.emit(EV_STARTED)
        assertEquals(StreamConnectionStatus.Connected, now.status)
    }

    private fun Harness.drop(code: Int = noNetwork) {
        bridge.emit(EV_TERMINATED, code)
    }

    @Test
    fun aDroppedStream_comesBackWithTheSameSettings() = reconnectTest { h ->
        h.client.connect(h.config.copy(resolution = StreamResolution.HD_1080P, replaceRunningApp = true))
        h.bridge.emit(EV_STARTED)
        h.drop()
        assertEquals(StreamConnectionStatus.Reconnecting, h.now.status)
        assertEquals(1, h.now.reconnectTry)
        assertEquals("not at once", 1, h.gateway.launches)

        advanceTimeBy(2_100)
        assertEquals(2, h.gateway.launches)
        assertEquals(StreamResolution.HD_1080P, h.gateway.launchConfig?.resolution)
        assertEquals("closing an app was meant for one start", false, h.gateway.launchConfig?.replaceRunningApp)
        assertEquals("still coming back", StreamConnectionStatus.Reconnecting, h.now.status)
        h.bridge.emit(EV_STARTED)
        assertEquals(StreamConnectionStatus.Connected, h.now.status)
        assertEquals(0, h.now.reconnectTry)
    }

    @Test
    fun everyTry_looksForTheWayAgain() = reconnectTest { h ->
        h.stream()
        assertEquals(StreamTransportMode.DIRECT_UDP, h.now.activeTransport)
        h.lan = false
        h.drop()
        advanceTimeBy(2_100)
        assertEquals(1, h.remoteGateway.launches)
        assertEquals("no sign-in is asked for", listOf(true), h.tailnet.quietCalls)
        h.bridge.emit(EV_STARTED)
        assertEquals(StreamTransportMode.TAILNET, h.now.activeTransport)
    }

    @Test
    fun aPcThatStaysSilent_isTriedFiveTimesAndThenTheReasonIsShown() = reconnectTest { h ->
        h.stream()
        h.gateway.checkError = IOException("timeout")
        h.drop()
        val seen = mutableSetOf<Int>()
        repeat(40) {
            if (h.now.status == StreamConnectionStatus.Reconnecting) seen += h.now.reconnectTry
            advanceTimeBy(1_000)
        }
        assertEquals((1..MAX_RECONNECTS).toSet(), seen)
        assertEquals(StreamConnectionStatus.Error, h.now.status)
        assertEquals(StreamFailure.NO_ANSWER, h.now.failure)
        assertEquals(0, h.now.reconnectTry)

        h.gateway.checkError = null
        advanceTimeBy(allTriesMs)
        assertEquals("nothing starts after the error", 1, h.gateway.launches)
        h.stream()
    }

    @Test
    fun aTryThatHangs_isCountedAndEnds() = reconnectTest { h ->
        h.stream()
        h.gateway.launchGate = CompletableDeferred()
        h.drop()
        advanceTimeBy(allTriesMs)
        assertEquals(StreamConnectionStatus.Error, h.now.status)
        assertEquals(StreamFailure.NO_ANSWER, h.now.failure)
        assertEquals(1 + MAX_RECONNECTS, h.gateway.launches)
    }

    @Test
    fun anEngineThatFailsOrNeverAnswers_isCountedToo() = reconnectTest { h ->
        h.stream()
        h.drop()
        advanceTimeBy(2_100)
        h.bridge.emit(EV_STAGE_FAILED, 4, -1, "RTSP handshake")
        h.bridge.emit(EV_START_RESULT, -1)
        h.bridge.emit(EV_STARTED)
        assertEquals("a try that failed cannot connect any more", StreamConnectionStatus.Reconnecting, h.now.status)
        advanceTimeBy(4_100)
        assertEquals(2, h.now.reconnectTry)
        assertEquals(3, h.gateway.launches)
        advanceTimeBy(StreamReconnects.TRY_LIMIT_MS)
        assertEquals("the engine said nothing at all", 3, h.now.reconnectTry)
    }

    @Test
    fun aStreamThatAlwaysBreaksOffAfterAMoment_isNotStartedForEver() = reconnectTest { h ->
        h.stream()
        repeat(MAX_RECONNECTS) {
            h.drop()
            advanceTimeBy(11_000)
            h.bridge.emit(EV_STARTED)
            assertEquals(StreamConnectionStatus.Connected, h.now.status)
        }
        h.drop()
        assertEquals(StreamConnectionStatus.Error, h.now.status)
        assertEquals(StreamFailure.LOST, h.now.failure)
    }

    @Test
    fun aStreamThatRanWell_getsAllItsTriesBack() = reconnectTest { h ->
        h.stream()
        h.drop()
        advanceTimeBy(2_100)
        h.bridge.emit(EV_STARTED)
        advanceTimeBy(StreamReconnects.STABLE_MS + 1_000)
        h.drop()
        assertEquals(1, h.now.reconnectTry)
    }

    @Test
    fun aPcThatForgotThisDevice_isNotPairedByItself() = reconnectTest { h ->
        h.stream()
        h.gateway.pairing = PairingCheck.NotPaired
        h.drop()
        advanceTimeBy(allTriesMs)
        assertEquals(StreamConnectionStatus.Error, h.now.status)
        assertEquals(StreamFailure.NOT_PAIRED, h.now.failure)
        assertNull(h.gateway.pairedPin)
        assertNull(h.now.pairingPin)

        h.client.connect(h.config)
        assertEquals("asked for by the user", "4821", h.gateway.pairedPin)
    }

    @Test
    fun anAnswerThatBreaksOff_isTriedAgain() = reconnectTest { h ->
        h.stream()
        h.gateway.launchError = IOException("unexpected end of stream")
        h.drop()
        advanceTimeBy(allTriesMs)
        assertEquals(1 + MAX_RECONNECTS, h.gateway.launches)
        assertEquals(StreamFailure.NOT_READY, h.now.failure)
        assertEquals("The PC stopped answering.", h.now.errorMessage)
    }

    @Test
    fun aPairingThatCannotBeProvenDuringATry_isTriedAgain() = reconnectTest { h ->
        h.stream()
        h.gateway.launchError = NvPairingUnknownException()
        h.drop()
        advanceTimeBy(4_000)
        assertEquals(StreamConnectionStatus.Reconnecting, h.now.status)
        h.gateway.launchError = null
        advanceTimeBy(10_000)
        assertEquals(StreamConnectionStatus.Reconnecting, h.now.status)
        assertEquals("the try after it got through to the engine", 3, h.gateway.launches)
    }

    @Test
    fun aRefusal_endsItAtOnce() = reconnectTest { h ->
        h.stream()
        h.gateway.launchError = NvHttpException("Game is no longer offered by the host.")
        h.drop()
        advanceTimeBy(allTriesMs)
        assertEquals(StreamFailure.REFUSED, h.now.failure)
        assertEquals("Game is no longer offered by the host.", h.now.errorMessage)
        assertEquals(2, h.gateway.launches)
    }

    @Test
    fun whoeverEndsTheStream_endsItsReturn() = reconnectTest { h ->
        for (waitMs in listOf(0L, 2_100L)) {
            h.stream()
            h.drop()
            advanceTimeBy(waitMs)
            val launches = h.gateway.launches
            h.client.disconnect()
            assertEquals(StreamConnectionState(targetHostIp = h.config.hostIp), h.now)
            advanceTimeBy(allTriesMs)
            assertEquals(StreamConnectionStatus.Disconnected, h.now.status)
            assertEquals(launches, h.gateway.launches)
        }
        h.stream()
        h.drop()
        h.client.forgetPairing(h.config)
        advanceTimeBy(allTriesMs)
        assertEquals(StreamConnectionStatus.NotPaired, h.now.status)
    }

    @Test
    fun aNewStart_replacesTheReturn() = reconnectTest { h ->
        h.stream()
        h.gateway.checkError = IOException("timeout")
        h.drop()
        advanceTimeBy(3_000)
        h.gateway.checkError = null
        h.stream()
        val launches = h.gateway.launches
        advanceTimeBy(allTriesMs)
        assertEquals(StreamConnectionStatus.Connected, h.now.status)
        assertEquals(launches, h.gateway.launches)
        h.drop()
        assertEquals("a new start has all its tries", 1, h.now.reconnectTry)
    }

    @Test
    fun endsThatAreNoDrop_areNotRepeated() = reconnectTest { h ->
        for (code in listOf(0, -102, -103, -104)) {
            h.stream()
            val launches = h.gateway.launches
            h.drop(code)
            assertTrue(h.now.status in setOf(StreamConnectionStatus.Disconnected, StreamConnectionStatus.Error))
            advanceTimeBy(allTriesMs)
            assertEquals("code $code", launches, h.gateway.launches)
        }
        h.client.connect(h.config)
        h.drop()
        assertEquals("it never ran", StreamConnectionStatus.Error, h.now.status)
    }

    @Test
    fun settingsOfAnotherPc_doNotReachTheStreamThatComesBack() = reconnectTest { h ->
        h.stream()
        h.drop()
        h.client.updateConfig(h.config.copy(hostIp = "192.0.2.40", resolution = StreamResolution.WUXGA_1200P))
        advanceTimeBy(2_100)
        assertEquals(StreamResolution.HD_1080P, h.gateway.launchConfig?.resolution)
        assertEquals(h.config.hostIp, h.gateway.launchConfig?.hostIp)
    }

    @Test
    fun anAppThatWasClosedOnThePc_isNotOpenedAgain() = reconnectTest { h ->
        h.stream()
        h.gateway.launchError = NvNothingRunsException()
        h.drop(-1)
        advanceTimeBy(allTriesMs)
        assertEquals(true, h.gateway.launchedWith.last().resumeOnly)
        assertEquals("the user's own start opens it", false, h.gateway.launchedWith.first().resumeOnly)
        assertEquals(2, h.gateway.launches)
        assertEquals(StreamConnectionStatus.Disconnected, h.now.status)
        assertEquals("The host ended the stream", h.now.errorMessage)
    }

    /** Without Wi-Fi the way leads through Tailscale, which asks for a sign-in although the user is at home. */
    @Test
    fun aSignInThatTailscaleAsksFor_isShownAfterThreeTries() = reconnectTest { h ->
        val signIn = StreamRouteException(StreamFailure.TAILSCALE_SIGN_IN, "Sign in", "https://login.example.com/a/1")
        for (wifiComesBack in listOf(true, false)) {
            h.gateway.checkError = null
            h.stream()
            h.gateway.checkError = signIn
            h.drop()
            advanceTimeBy(7_000)
            assertEquals(StreamConnectionStatus.Reconnecting, h.now.status)
            assertEquals(3, h.now.reconnectTry)
            if (wifiComesBack) h.gateway.checkError = null
            advanceTimeBy(6_000)
            if (wifiComesBack) h.bridge.emit(EV_STARTED)
            val expected = if (wifiComesBack) StreamConnectionStatus.Connected else StreamConnectionStatus.Error
            assertEquals(expected, h.now.status)
        }
        assertEquals("https://login.example.com/a/1", h.now.loginUrl)
    }

    @Test
    fun settingsChangedWhileItComesBack_areUsedFromTheNextTryOn() = reconnectTest { h ->
        h.client.connect(h.config.copy(appId = 2, appTitle = "Game", start = 1))
        h.bridge.emit(EV_STARTED)
        h.drop()
        h.client.updateConfig(h.config.copy(resolution = StreamResolution.WUXGA_1200P, appId = 1, start = 2))
        assertEquals("nothing starts at once", 1, h.gateway.launches)
        assertEquals(1L, h.now.session?.start)
        advanceTimeBy(2_100)
        val used = h.gateway.launchConfig!!
        assertEquals(StreamResolution.WUXGA_1200P, used.resolution)
        assertEquals("the app stays", 2, used.appId)
        assertEquals(used, h.now.session)
        assertEquals(2L, used.start)
    }

    /** Without a picked id the PC may open another app than the one that was named. That one comes back. */
    @Test
    fun theAppThatThePcReallyOpened_isNamedAndTakenUpAgain() = reconnectTest { h ->
        h.gateway.opens = "Game"
        h.stream()
        assertEquals("Game", h.now.session?.appTitle)
        h.drop()
        advanceTimeBy(2_100)
        assertEquals("Game", h.gateway.launchConfig?.appTitle)
    }
}
