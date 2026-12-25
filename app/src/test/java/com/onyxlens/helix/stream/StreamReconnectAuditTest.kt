package com.onyxlens.helix.stream

import com.onyxlens.helix.core.model.MAX_RECONNECTS
import com.onyxlens.helix.core.model.StreamCodec
import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamFailure
import com.onyxlens.helix.core.model.StreamResolution
import com.onyxlens.helix.core.model.StreamTransportMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Extra event/state coverage for StreamSession, StreamReconnects, and DualPathMoonlightClient. */
@OptIn(ExperimentalCoroutinesApi::class)
class StreamReconnectAuditTest {

    private val run = 1
    private val config = StreamConfig(hostIp = "192.0.2.20", hostName = "desk", appTitle = "Desktop", start = 7)
    private val lost = StreamEnd(StreamFailure.LOST, "Connection lost (error -1)")
    private val silent = StreamEnd(StreamFailure.NO_ANSWER, "The PC did not answer.")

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
        assertEquals(StreamConnectionStatus.Connected, client.state.value.status)
    }

    @Test
    fun routeChosenStageEngineBeginsAndLaunched_inEveryState() {
        val idle = StreamSession()
        val starting = StreamSession.starting(config).engineBegins(run)
        val pairing = StreamSession.starting(config).pairingAsked("4821")
        val running = starting.connected(epochMs = 5)
        val dropped = running.failed(lost, canComeBack = true)
        val trying = dropped.nextTry().tryBegins().engineBegins(run)
        val broken = starting.failed(silent)
        val states = listOf(idle, starting, pairing, running, dropped, trying, broken)

        data class Event(val name: String, val happens: StreamSession.() -> StreamSession, val changed: List<Boolean>)

        val rows = listOf(
            Event(
                "routeChosen",
                { routeChosen(StreamTransportMode.TAILNET) },
                listOf(false, true, true, false, false, true, false),
            ),
            Event("stage", { stage("Launching") }, listOf(false, true, false, false, false, false, false)),
            Event("engineBegins", { engineBegins(run + 1) }, listOf(false, true, true, false, false, true, false)),
            Event("launched", { launched("Game") }, listOf(false, true, true, false, false, true, false)),
        )

        for (event in rows) {
            states.forEachIndexed { index, before ->
                val action = event.happens
                val after = before.action()
                assertEquals("${event.name} at index $index", event.changed[index], after != before)
                assertEquals("${event.name} twice at index $index", after, after.action())
            }
        }
    }

    @Test
    fun signInRetryRules_differBetweenAutoAndForcedTailnet() {
        val signIn = StreamEnd(StreamFailure.TAILSCALE_SIGN_IN, "Sign in", "https://login.example.com/a/1")
        assertTrue(StreamReconnects.isWorthAnotherTry(signIn, tries = 0, StreamTransportMode.AUTO))
        assertTrue(StreamReconnects.isWorthAnotherTry(signIn, tries = 2, StreamTransportMode.AUTO))
        assertFalse(StreamReconnects.isWorthAnotherTry(signIn, tries = 3, StreamTransportMode.AUTO))
        assertFalse(StreamReconnects.isWorthAnotherTry(signIn, tries = 0, StreamTransportMode.TAILNET))
        assertFalse(StreamReconnects.isWorthAnotherTry(signIn, tries = 0, StreamTransportMode.DIRECT_UDP))
    }

    @Test
    fun mixedRetryableFailures_neverExceedMaxReconnects() {
        val retryables = listOf(
            StreamFailure.LOST,
            StreamFailure.NO_ANSWER,
            StreamFailure.NOT_READY,
            StreamFailure.ENGINE,
            StreamFailure.TAILSCALE,
        )
        var session = StreamSession.starting(config).connected(epochMs = 1).failed(lost, canComeBack = true)
        for (index in 1..MAX_RECONNECTS) {
            session = session.nextTry()
            assertEquals(index, session.shown.reconnectTry)
            session = session.tryBegins().failed(StreamEnd(retryables[index - 1], "err $index"))
        }
        session = session.nextTry()
        assertEquals(StreamConnectionStatus.Error, session.shown.status)
        assertEquals(StreamFailure.TAILSCALE, session.shown.failure)
        assertEquals(0, session.shown.reconnectTry)
    }

    @Test
    fun nonRetryableFailures_stopImmediatelyOnFirstTry() {
        val nonRetryable = listOf(
            StreamFailure.REFUSED,
            StreamFailure.NOT_PAIRED,
            StreamFailure.PIN_REJECTED,
            StreamFailure.PAIRING_BUSY,
            StreamFailure.PAIRING_FAILED,
        )
        for (failure in nonRetryable) {
            val end = StreamEnd(failure, "x")
            assertFalse(failure.name, StreamReconnects.isWorthAnotherTry(end, 0, StreamTransportMode.AUTO))
        }
    }

    @Test
    fun routeSwitchesBackFromTailnetToDirect_onLaterReconnectTry() = reconnectTest { h ->
        h.stream()
        h.lan = false
        h.bridge.emit(EV_TERMINATED, -101)
        advanceTimeBy(2_100)
        assertEquals(1, h.remoteGateway.launches)
        h.bridge.emit(EV_STARTED)
        assertEquals(StreamTransportMode.TAILNET, h.client.state.value.activeTransport)

        h.lan = true
        h.bridge.emit(EV_TERMINATED, -101)
        // tries is now 2 because STABLE_MS has not elapsed, so backoff is PAUSE_MS * 2 = 4_000 ms.
        advanceTimeBy(4_100)
        assertEquals(2, h.gateway.launches)
        h.bridge.emit(EV_STARTED)
        assertEquals(StreamTransportMode.DIRECT_UDP, h.client.state.value.activeTransport)
    }

    @Test
    fun updateConfig_preservesHostNameAndLaunchedAppTitle() = reconnectTest { h ->
        h.gateway.opens = "Game"
        h.client.connect(h.config.copy(hostName = "desk", appId = null, appTitle = "Desktop", start = 1))
        h.bridge.emit(EV_STARTED)
        assertEquals("Game", h.client.state.value.session?.appTitle)
        assertEquals("desk", h.client.state.value.session?.hostName)

        h.client.updateConfig(
            h.config.copy(
                hostName = null,
                appId = 1,
                appTitle = "Desktop",
                codec = StreamCodec.AV1,
                resolution = StreamResolution.QHD_1440P,
                start = 2,
            ),
        )
        h.bridge.emit(EV_STARTED)
        assertEquals("Game", h.client.state.value.session?.appTitle)
        assertEquals("desk", h.client.state.value.session?.hostName)
        assertEquals(StreamCodec.AV1, h.client.state.value.session?.codec)
        assertEquals(2L, h.client.state.value.session?.start)
    }

    @Test
    fun disconnectDuringTrying_stopsAndNeverReconnects() = reconnectTest { h ->
        val allTriesMs = 5 * StreamReconnects.TRY_LIMIT_MS + 15 * StreamReconnects.PAUSE_MS + 1_000
        h.stream()
        h.gateway.launchGate = kotlinx.coroutines.CompletableDeferred()
        h.bridge.emit(EV_TERMINATED, -101)
        advanceTimeBy(2_500)
        assertEquals(2, h.gateway.launches)
        h.client.disconnect()
        assertEquals(StreamConnectionStatus.Disconnected, h.client.state.value.status)
        advanceTimeBy(allTriesMs)
        assertEquals(StreamConnectionStatus.Disconnected, h.client.state.value.status)
        assertEquals(2, h.gateway.launches)
    }

    @Test
    fun oldEngineEventDuringReconnectTry_isIgnored() = reconnectTest { h ->
        h.stream()
        val oldListener = h.bridge.listener
        h.bridge.emit(EV_TERMINATED, -101)
        advanceTimeBy(2_100)
        // A stale termination from the engine run before the drop must not end the new try.
        oldListener?.invoke(NativeStreamEvent.ConnectionTerminated(-102))
        h.bridge.emit(EV_STARTED)
        assertEquals(StreamConnectionStatus.Connected, h.client.state.value.status)
    }

    @Test
    fun updateConfigWhileReconnecting_doesNotStartSessionImmediatelyAndKeepsResumeOnly() = reconnectTest { h ->
        h.stream()
        h.bridge.emit(EV_TERMINATED, -101)
        h.client.updateConfig(h.config.copy(codec = StreamCodec.AV1, replaceRunningApp = true, start = 9))
        assertEquals(1, h.gateway.launches)
        advanceTimeBy(2_100)
        val launched = h.gateway.launchConfig!!
        assertEquals(StreamCodec.AV1, launched.codec)
        assertEquals(true, launched.resumeOnly)
        assertEquals(false, launched.replaceRunningApp)
    }
}
