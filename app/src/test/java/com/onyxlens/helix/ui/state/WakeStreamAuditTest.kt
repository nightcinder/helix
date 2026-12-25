package com.onyxlens.helix.ui.state

import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.StreamCodec
import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamFailure
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.stream.PcAnswer
import com.onyxlens.helix.core.stream.PcWaker
import com.onyxlens.helix.core.stream.WakeFailure
import com.onyxlens.helix.core.stream.WakeRefusal
import com.onyxlens.helix.ui.FakeAuthManager
import com.onyxlens.helix.ui.FakeClipboardBridge
import com.onyxlens.helix.ui.FakeHomelabRepository
import com.onyxlens.helix.ui.FakeMoonlightStreamClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** What happens to a wait for a PC when Termix, the PC, another window or a press comes in between. */
@OptIn(ExperimentalCoroutinesApi::class)
class WakeStreamAuditTest {

    private class FakeWaker : PcWaker {
        override val signedIn = MutableStateFlow(true)
        var refusal: WakeRefusal? = null
        var up: Boolean? = false
        var wakes = 0

        override suspend fun wake(host: TermixHost): WakeRefusal? {
            wakes++
            return refusal
        }

        override suspend fun isUp(host: TermixHost): Boolean? = up
    }

    private val desk = TermixHost(id = 3, name = "desk", ip = "192.0.2.20")
    private val nas = TermixHost(id = 2, name = "nas", ip = "192.0.2.30")
    private val client = FakeMoonlightStreamClient().apply { takesStreams = { false } }
    private val waker = FakeWaker()
    private lateinit var viewModel: StreamViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
        viewModel = StreamViewModel(client, FakeClipboardBridge())
        viewModel.onLaunchScreen(shown = true)
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun session(
        hostIp: String,
        status: StreamConnectionStatus,
        start: Long,
        failure: StreamFailure? = null,
        hostName: String? = null,
    ) = StreamConnectionState(
        status = status,
        targetHostIp = hostIp,
        failure = failure,
        errorMessage = if (failure != null) "err" else null,
        session = StreamConfig(hostIp = hostIp, hostName = hostName, start = start),
    )

    private fun TestScope.setReconnecting(host: TermixHost, start: Long) {
        client._state.value = session(host.ip, StreamConnectionStatus.Reconnecting, start, hostName = host.name)
        runCurrent()
    }

    @Test
    fun wakeWait_extraEventsAcrossAllPhases() {
        val mine = 7L
        val sending = WakeWait(desk)
        val waiting = sending.wakeAnswered(null)
        val asked = waiting.pcAsked(PcAnswer.Ready, number = mine)
        val starting = asked.startTaken(session(desk.ip, StreamConnectionStatus.Connecting, mine))
        val over = waiting.sessionIs(session(desk.ip, StreamConnectionStatus.Connected, mine))
        val states = listOf(sending, waiting, asked, starting, over)

        data class Event(val name: String, val happens: (WakeWait) -> WakeWait, val phases: String)

        val rows = listOf(
            Event("termix says up", { it.termixSaid(true) }, "SENDING WAITING ASKED STARTING OVER"),
            Event("termix says down", { it.termixSaid(false) }, "SENDING WAITING ASKED STARTING OVER"),
            Event("termix silent", { it.termixSaid(null) }, "SENDING WAITING ASKED STARTING OVER"),
            Event(
                "reconnecting elsewhere",
                { it.sessionIs(session(nas.ip, StreamConnectionStatus.Reconnecting, 9)) },
                "OVER OVER ASKED OVER OVER",
            ),
            Event(
                "connecting elsewhere",
                { it.sessionIs(session(nas.ip, StreamConnectionStatus.Connecting, 9)) },
                "OVER OVER ASKED OVER OVER",
            ),
            Event(
                "startTaken with Pairing",
                { it.startTaken(session(desk.ip, StreamConnectionStatus.Pairing, mine)) },
                "SENDING WAITING OVER STARTING OVER",
            ),
            Event(
                "startTaken with Connected",
                { it.startTaken(session(desk.ip, StreamConnectionStatus.Connected, mine)) },
                "SENDING WAITING OVER STARTING OVER",
            ),
            Event(
                "startTaken with NOT_READY",
                { it.startTaken(session(desk.ip, StreamConnectionStatus.Error, mine, StreamFailure.NOT_READY)) },
                "SENDING WAITING WAITING STARTING OVER",
            ),
            Event(
                "startTaken with REFUSED",
                { it.startTaken(session(desk.ip, StreamConnectionStatus.Error, mine, StreamFailure.REFUSED)) },
                "SENDING WAITING OVER STARTING OVER",
            ),
        )
        for (event in rows) {
            val expected = event.phases.split(" ")
            states.forEachIndexed { index, before ->
                val after = event.happens(before)
                assertEquals("${event.name} while ${before.phase}", expected[index], after.phase.name)
                if (before.phase == WakePhase.OVER) assertEquals("${event.name} late", before, after)
            }
        }
    }

    @Test
    fun wakeDuringReconnect_samePc_sendsNoWakeAndLeavesReconnectAlone() = runTest {
        viewModel.selectHost(desk)
        setReconnecting(desk, start = 10)
        viewModel.wakeAndStart(desk, waker)
        runCurrent()
        assertEquals(0, waker.wakes)
        assertNull(viewModel.uiState.value.wake)
        assertEquals(StreamConnectionStatus.Reconnecting, client.state.value.status)
    }

    @Test
    fun wakeDuringReconnect_otherPcStartedHere_stopsReconnectThenWakesOther() = runTest {
        viewModel.selectHost(desk)
        viewModel.connect()
        runCurrent()
        val deskStart = client.lastConnectedConfig!!.start
        setReconnecting(desk, start = deskStart)

        client.takesStreams = { it.hostIp == nas.ip }
        viewModel.wakeAndStart(nas, waker)
        advanceUntilIdle()
        assertEquals(1, client.disconnects)
        assertEquals(1, waker.wakes)
        assertEquals(nas.ip, client.lastConnectedConfig?.hostIp)
        assertEquals(StreamConnectionStatus.Connected, client.state.value.status)
    }

    @Test
    fun wakeDuringReconnect_otherPcStartedElsewhere_doesNotStopItOrWake() = runTest {
        setReconnecting(desk, start = 999)
        viewModel.wakeAndStart(nas, waker)
        runCurrent()
        assertEquals(0, client.disconnects)
        assertEquals(0, waker.wakes)
        assertNull(viewModel.uiState.value.wake)
        assertEquals(StreamConnectionStatus.Reconnecting, client.state.value.status)
        assertEquals(desk.ip, client.state.value.targetHostIp)
    }

    @Test
    fun twoLaunchScreens_closingOneKeepsWait_closingBothEndsIt() = runTest {
        viewModel.onLaunchScreen(shown = true)
        viewModel.selectHost(desk)
        viewModel.wakeAndStart(desk, waker)
        runCurrent()
        assertTrue(viewModel.uiState.value.wake is WakeState.Waiting)

        viewModel.onLaunchScreen(shown = false)
        advanceTimeBy(5_000)
        assertTrue("second launch screen still visible", viewModel.uiState.value.wake is WakeState.Waiting)

        viewModel.onLaunchScreen(shown = false)
        advanceTimeBy(2_500)
        assertNull(viewModel.uiState.value.wake)
    }

    @Test
    fun wakeAndStart_secondPcPickedDuringWaiting_cancelsFirstWait() = runTest {
        viewModel.selectHost(desk)
        viewModel.wakeAndStart(desk, waker)
        runCurrent()
        client.takesStreams = { true }
        viewModel.selectHost(nas)
        advanceUntilIdle()
        assertNull(viewModel.uiState.value.wake)
        assertEquals(0, client.connects)
    }

    @Test
    fun wakeAndStart_settingsChangedBeforeAnswer_usesNewSettings() = runTest {
        viewModel.selectHost(desk)
        viewModel.wakeAndStart(desk, waker)
        runCurrent()
        viewModel.setCodec(StreamCodec.AV1)
        client.takesStreams = { true }
        advanceUntilIdle()
        assertEquals(StreamCodec.AV1, client.lastConnectedConfig?.codec)
    }

    @Test
    fun wakeAndStart_alreadyStarting_whenOtherWindowInterrupts_stopsWaiting() = runTest {
        val other = StreamViewModel(client, FakeClipboardBridge())
        client.takesStreams = { true }
        client.keepsConnecting = true
        viewModel.selectHost(desk)
        viewModel.wakeAndStart(desk, waker)
        runCurrent()
        assertTrue(viewModel.uiState.value.wake is WakeState.Waiting)
        assertEquals(true, (viewModel.uiState.value.wake as WakeState.Waiting).starting)

        other.selectHost(nas)
        other.connect()
        runCurrent()
        assertNull(viewModel.uiState.value.wake)
        assertEquals(nas.ip, client.state.value.targetHostIp)
    }

    @Test
    fun wakeAndStart_doesNotReplaceSessionStartedBetweenCheckAndConnect() = runTest {
        val localClient = FakeMoonlightStreamClient().apply { takesStreams = { true } }
        var injected = false
        val wake = WakeAndStart(
            host = desk,
            waker = FakeWaker(),
            client = localClient,
            config = { StreamConfig(hostIp = desk.ip, hostName = desk.name) },
            nextStart = {
                if (!injected) {
                    injected = true
                    localClient._state.value = session(nas.ip, StreamConnectionStatus.Connecting, start = 99)
                }
                1L
            },
            show = {},
            onSignedOut = {},
        )
        wake.run()
        assertEquals("Window 2's nas session must not be replaced", nas.ip, localClient.state.value.targetHostIp)
    }

    @Test
    fun staleWakeFailure_notNow_doesNotDisconnectAnotherWindowsError() = runTest {
        waker.refusal = WakeRefusal(WakeFailure.REFUSED, "nope")
        viewModel.selectHost(desk)
        viewModel.wakeAndStart(desk, waker)
        runCurrent()
        assertTrue(viewModel.uiState.value.wake is WakeState.Failed)

        client.fail(
            StreamFailure.NO_ANSWER,
            "nas did not answer",
            hostIp = nas.ip,
            session = StreamConfig(hostIp = nas.ip, hostName = nas.name, start = 99),
        )
        runCurrent()

        viewModel.dismissError()
        advanceUntilIdle()
        assertNull(viewModel.uiState.value.wake)
        assertEquals("nas error belongs to another window", 0, client.disconnects)
        assertEquals(StreamConnectionStatus.Error, client.state.value.status)
    }

    @Test
    fun staleWakeFailure_tryAgainWhileAnotherWindowReconnects_keepsClearReason() = runTest {
        waker.refusal = WakeRefusal(WakeFailure.NO_DEVICE)
        viewModel.selectHost(desk)
        viewModel.wakeAndStart(desk, waker)
        runCurrent()
        setReconnecting(nas, start = 99)

        val seen = mutableListOf<WakeState?>()
        viewModel.wakeAndStart(desk, waker)
        seen += viewModel.uiState.value.wake
        runCurrent()
        seen += viewModel.uiState.value.wake
        assertEquals("should not flash Waiting when another window is already reconnecting", null, seen.first())
    }

    @Test
    fun termixPcWaker_missingHost_returnsUnknownInsteadOfFalse() = runTest {
        val repository = FakeHomelabRepository()
        repository._hosts.value = listOf(nas.copy(status = HostStatus.ONLINE))
        val pcWaker = TermixPcWaker(FakeAuthManager(), repository, monitoringRepository = null)
        assertNull(pcWaker.isUp(desk))
    }
}
