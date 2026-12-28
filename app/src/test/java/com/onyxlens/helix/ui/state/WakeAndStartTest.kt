package com.onyxlens.helix.ui.state

import androidx.lifecycle.ViewModelStore
import com.onyxlens.helix.core.model.AppDiscovery
import com.onyxlens.helix.core.model.HostAppCatalog
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.StreamCodec
import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamFailure
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.stream.PcWaker
import com.onyxlens.helix.core.stream.WakeFailure
import com.onyxlens.helix.core.stream.WakeRefusal
import com.onyxlens.helix.ui.FakeClipboardBridge
import com.onyxlens.helix.ui.FakeMoonlightStreamClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** "Wake and start": every way in which it can end, and that nothing starts after it has ended. */
@OptIn(ExperimentalCoroutinesApi::class)
class WakeAndStartTest {

    private class FakeWaker : PcWaker {
        override val signedIn = MutableStateFlow(true)
        var refusal: WakeRefusal? = null
        var gate: CompletableDeferred<Unit>? = null
        var up: Boolean? = false
        var wakes = 0

        override suspend fun wake(host: TermixHost): WakeRefusal? {
            wakes++
            gate?.awaitDeaf()
            return refusal
        }

        /** Holds the check of the PC until it is completed. */
        var upGate: CompletableDeferred<Unit>? = null

        override suspend fun isUp(host: TermixHost): Boolean? {
            upGate?.awaitDeaf()
            return up
        }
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

    private val wake: WakeState? get() = viewModel.uiState.value.wake

    private fun TestScope.wakeUp() {
        viewModel.selectHost(desk)
        viewModel.wakeAndStart(desk, waker)
        runCurrent()
    }

    /** Longer than any wait: whatever wanted to start by itself has done so. */
    private fun TestScope.muchLater() {
        client.takesStreams = { true }
        advanceUntilIdle()
    }

    @Test
    fun startsByItselfWhenThePcTakesStreams() = runTest {
        wakeUp()
        assertEquals(1, waker.wakes)
        advanceTimeBy(30_000)
        assertTrue(wake is WakeState.Waiting)
        assertTrue((wake as WakeState.Waiting).progress > 0f)
        assertEquals(0, client.connects)

        client.takesStreams = { it.hostIp == desk.ip }
        advanceTimeBy(6_000)
        assertEquals(1, client.connects)
        assertEquals(desk.ip, client.lastConnectedConfig?.hostIp)
        assertNull(wake)
        advanceUntilIdle()
        assertEquals("one stream, not one per check", 1, client.connects)
        assertEquals(StreamConnectionStatus.Connected, viewModel.uiState.value.streamState.status)
    }

    @Test
    fun aRefusedWake_isSaidAtOnceAndNothingWaits() = runTest {
        for (failure in listOf(WakeFailure.NO_DEVICE, WakeFailure.REFUSED, WakeFailure.NOT_SENT)) {
            waker.refusal = WakeRefusal(failure, "Termix's words")
            wakeUp()
            assertEquals(WakeState.Failed(desk, failure, "Termix's words"), wake)
        }
        muchLater()
        assertEquals(0, client.connects)
    }

    @Test
    fun aPcThatStaysSilent_endsAfterTwoMinutes() = runTest {
        wakeUp()
        advanceTimeBy(119_000)
        assertTrue(wake is WakeState.Waiting)
        advanceTimeBy(10_000)
        assertEquals(WakeState.Failed(desk, WakeFailure.DID_NOT_WAKE), wake)
        muchLater()
        assertEquals(0, client.connects)

        client.takesStreams = { true }
        viewModel.wakeAndStart(desk, waker)
        advanceUntilIdle()
        assertEquals("try again wakes again", 2, waker.wakes)
        assertEquals(1, client.connects)
    }

    @Test
    fun termixSilentWhileWaiting_isSaidAndThePcIsStillAsked() = runTest {
        waker.up = null
        wakeUp()
        advanceTimeBy(11_000)
        assertNull((wake as WakeState.Waiting).seenUp)
        client.takesStreams = { true }
        advanceTimeBy(6_000)
        assertEquals(1, client.connects)
    }

    @Test
    fun termixSilentUntilTheEnd_leavesItOpenWhetherThePcIsOn() = runTest {
        waker.up = null
        wakeUp()
        advanceUntilIdle()
        assertEquals(WakeState.Failed(desk, WakeFailure.UNKNOWN), wake)
    }

    @Test
    fun aPcThatIsOnButDoesNotStream_isToldApartFromOneThatSleeps() = runTest {
        waker.up = true
        wakeUp()
        advanceUntilIdle()
        assertEquals(WakeState.Failed(desk, WakeFailure.NOT_STREAMING), wake)
    }

    @Test
    fun aStartThatComesTooEarly_isRepeated() = runTest {
        client.takesStreams = { true }
        client.endings += listOf(StreamFailure.NO_ANSWER, StreamFailure.NOT_READY, StreamFailure.ENGINE)
        wakeUp()
        assertTrue("the error of a try is not the end", wake is WakeState.Waiting)
        advanceUntilIdle()
        assertEquals(4, client.connects)
        assertEquals(StreamConnectionStatus.Connected, viewModel.uiState.value.streamState.status)
        assertNull(wake)
    }

    @Test
    fun startsThatKeepFailing_endInTheReasonOfTheLastOne() = runTest {
        client.takesStreams = { true }
        client.endings += List(10) { StreamFailure.NOT_READY }
        wakeUp()
        advanceUntilIdle()
        assertEquals(WakeWait.MAX_STARTS, client.connects)
        assertNull(wake)
        assertEquals("try 4 failed", viewModel.uiState.value.streamState.errorMessage)
    }

    @Test
    fun aPairingThatCannotBeProven_isShownAfterTheFirstTry() = runTest {
        client.takesStreams = { true }
        client.endings += StreamFailure.PAIRING_UNKNOWN
        wakeUp()
        advanceUntilIdle()
        assertEquals("shown after the first refused try", 1, client.connects)
        assertNull(wake)
        assertEquals(StreamFailure.PAIRING_UNKNOWN, viewModel.uiState.value.streamState.failure)
    }

    @Test
    fun aRefusalThatNoRetryCures_isNotRepeated() = runTest {
        client.takesStreams = { true }
        for (failure in listOf(StreamFailure.REFUSED, StreamFailure.PIN_REJECTED, StreamFailure.TAILSCALE_SIGN_IN)) {
            val before = client.connects
            client.endings += failure
            wakeUp()
            advanceUntilIdle()
            assertEquals(failure.name, before + 1, client.connects)
            assertEquals(failure, viewModel.uiState.value.streamState.failure)
        }
    }

    /** What ends a wait, in every phase of it. Each of them is pressed twice, and the answers come late. */
    @Test
    fun whateverEndsTheWait_leavesNothingBehind() = runTest {
        val phases: Map<String, () -> Unit> = mapOf(
            "the wake is on its way" to { waker.gate = CompletableDeferred() },
            "the PC sleeps" to { client.takesStreams = { false } },
            "the PC is being asked" to { client.takesStreams = { awaitCancellation() } },
            "the stream starts" to { client.keepsConnecting = true },
        )
        val ends: Map<String, () -> Unit> = mapOf(
            "Cancel" to viewModel::disconnect,
            "Not now" to viewModel::dismissError,
            "another PC" to { viewModel.selectHost(nas) },
            "signing out" to { waker.signedIn.value = false },
        )
        for ((phase, arrange) in phases) {
            for ((end, press) in ends) {
                waker.gate = null
                waker.signedIn.value = true
                client.takesStreams = { true }
                client.keepsConnecting = false
                arrange()
                wakeUp()
                assertTrue(phase, wake is WakeState.Waiting)
                val connects = client.connects

                repeat(2) { press() }
                if (end == "signing out") runCurrent()
                assertNull("$end while $phase", wake)
                waker.gate?.complete(Unit)
                muchLater()
                assertNull("$end while $phase", wake)
                assertEquals("$end while $phase", connects, client.connects)
                assertEquals("$end while $phase", StreamConnectionStatus.Disconnected, client.state.value.status)
            }
        }
    }

    /** The real calls block a thread, and a cancelled one still takes until its timeout. No press waits for that. */
    @Test
    fun aQuestionThatDoesNotStop_holdsUpNeitherCancelNorTheNextStart() = runTest {
        val stuck = CompletableDeferred<Unit>()
        val phases: Map<String, () -> Unit> = mapOf(
            "the wake is on its way" to { waker.gate = stuck },
            "Termix is asked" to { waker.upGate = stuck },
            "the PC is asked" to {
                client.takesStreams = {
                    stuck.awaitDeaf()
                    true
                }
            },
            "Termix is asked during the start" to {
                waker.upGate = stuck
                client.takesStreams = { true }
                client.keepsConnecting = true
            },
        )
        for ((phase, arrange) in phases) {
            waker.gate = null
            waker.upGate = null
            client.takesStreams = { false }
            arrange()
            wakeUp()
            advanceTimeBy(11_000)
            assertTrue(phase, wake is WakeState.Waiting)
            val disconnects = client.disconnects
            viewModel.disconnect()
            runCurrent()
            assertTrue("Cancel while $phase", client.disconnects > disconnects)
            assertEquals("Cancel while $phase", StreamConnectionStatus.Disconnected, client.state.value.status)

            client.keepsConnecting = false
            viewModel.connect()
            runCurrent()
            assertEquals("Start after $phase", StreamConnectionStatus.Connected, client.state.value.status)
            viewModel.disconnect()
            runCurrent()
        }
        val connects = client.connects
        stuck.complete(Unit)
        muchLater()
        assertEquals("a late answer starts nothing", connects, client.connects)
    }

    /** The client may be handing over a start that no longer can be stopped. The Cancel comes after it. */
    @Test
    fun aStartThatIsBeingHandedOver_isEndedOnceItLands() = runTest {
        client.takesStreams = { true }
        for (press in listOf(viewModel::disconnect, viewModel::dismissError, { viewModel.selectHost(nas) })) {
            val landing = CompletableDeferred<Unit>()
            client.connectGate = landing
            val connects = client.connects
            wakeUp()
            press()
            runCurrent()
            assertEquals(connects, client.connects)
            landing.complete(Unit)
            advanceUntilIdle()
            assertEquals("it went through", connects + 1, client.connects)
            assertEquals(StreamConnectionStatus.Disconnected, client.state.value.status)
        }
    }

    @Test
    fun startWithoutApps_saysSo_alsoAfterAWakeThatFailed() = runTest {
        client.discovery = { AppDiscovery.Loaded(HostAppCatalog(emptyList(), 0)) }
        waker.refusal = WakeRefusal(WakeFailure.NO_DEVICE)
        wakeUp()
        assertTrue(wake is WakeState.Failed)
        viewModel.connect()
        assertNull("it would hide why nothing starts", wake)
        assertEquals("Host has no apps to stream", viewModel.uiState.value.errorMessage)
    }

    @Test
    fun startRightAfterCancel_isNotEndedByIt() = runTest {
        client.takesStreams = { true }
        client.keepsConnecting = true
        wakeUp()
        client.keepsConnecting = false
        client.disconnectGate = CompletableDeferred()
        viewModel.disconnect()
        viewModel.connect()
        runCurrent()
        client.disconnectGate?.complete(Unit)
        advanceUntilIdle()
        assertEquals(StreamConnectionStatus.Connected, client.state.value.status)
        assertEquals(2, client.connects)
    }

    @Test
    fun aStreamOfAnotherWindow_endsTheWaitAndGoesOn() = runTest {
        val other = StreamViewModel(client, FakeClipboardBridge())
        wakeUp()
        advanceTimeBy(12_000)
        other.selectHost(nas)
        other.connect()
        runCurrent()
        assertNull(wake)
        muchLater()
        assertEquals(1, client.connects)
        assertEquals(0, client.disconnects)
        assertEquals(nas.ip, client.state.value.targetHostIp)

        viewModel.wakeAndStart(desk, waker)
        advanceUntilIdle()
        assertEquals("a button that was pressed late", nas.ip, client.state.value.targetHostIp)
        assertEquals("sends no wake either", 1, waker.wakes)
        assertNull(wake)
    }

    @Test
    fun aStreamThatBeginsWhileThePcIsAsked_isNotReplaced() = runTest {
        client.takesStreams = {
            client.connect(StreamConfig(hostIp = nas.ip))
            true
        }
        wakeUp()
        advanceUntilIdle()
        assertEquals(1, client.connects)
        assertEquals(nas.ip, client.state.value.targetHostIp)
        assertNull(wake)
    }

    @Test
    fun anotherWindowThatTakesOverDuringTheStart_isLeftAlone() = runTest {
        val other = StreamViewModel(client, FakeClipboardBridge())
        client.takesStreams = { true }
        client.keepsConnecting = true
        wakeUp()
        client.keepsConnecting = false
        other.selectHost(nas)
        other.connect()
        advanceUntilIdle()
        assertNull(wake)
        viewModel.selectHost(nas)
        advanceUntilIdle()
        assertEquals(nas.ip, client.state.value.targetHostIp)
        assertEquals(StreamConnectionStatus.Connected, client.state.value.status)
    }

    /** Also when each question takes long, as with a Tailscale that hangs, and whatever Termix says about the PC. */
    @Test
    fun awayFromHome_aPcWithoutAWayToIt_endsWithTheReason_andCanBeWokenAgain() = runTest {
        client.away = true
        client.refusalAwayFromHome = { "Only nas can stream away from home." }
        val ends = listOf(false to WakeFailure.NO_WAY, null to WakeFailure.NO_WAY, true to WakeFailure.ON_BUT_NO_WAY)
        for ((up, failure) in ends) for (seconds in listOf(0L, 13L, 26L)) {
            waker.up = up
            client.takesStreams = {
                delay(seconds * 1_000)
                false
            }
            wakeUp()
            advanceTimeBy(110_000)
            assertTrue("a way may still open", wake is WakeState.Waiting)
            advanceTimeBy(15_000)
            assertEquals(WakeState.Failed(desk, failure, "Only nas can stream away from home."), wake)
            assertEquals(0, client.connects)
        }
    }

    /** The user looks away and back again within the two seconds, and leaves for good after that. */
    @Test
    fun leavingTwice_countsFromTheLastTime() = runTest {
        wakeUp()
        viewModel.onLaunchScreen(shown = false)
        advanceTimeBy(1_500)
        viewModel.onLaunchScreen(shown = true)
        viewModel.onLaunchScreen(shown = false)
        advanceTimeBy(1_500)
        assertTrue(wake is WakeState.Waiting)
        advanceTimeBy(1_000)
        assertNull(wake)
    }

    @Test
    fun aSettingChangedDuringTheWait_isUsedForTheStart() = runTest {
        wakeUp()
        viewModel.setCodec(StreamCodec.AV1)
        muchLater()
        assertEquals(StreamCodec.AV1, client.lastConnectedConfig?.codec)
    }

    @Test
    fun theSamePcPickedAgain_isStillWaitedFor() = runTest {
        wakeUp()
        advanceTimeBy(10_000)
        viewModel.selectHost(desk.copy(status = HostStatus.ONLINE))
        assertTrue(wake is WakeState.Waiting)
        muchLater()
        assertEquals(1, waker.wakes)
        assertEquals(1, client.connects)
    }

    @Test
    fun aFailedWake_isStillSaidWhenTheSamePcIsPickedAgain() = runTest {
        waker.refusal = WakeRefusal(WakeFailure.NO_DEVICE)
        wakeUp()
        viewModel.selectHost(desk)
        assertEquals(WakeState.Failed(desk, WakeFailure.NO_DEVICE), wake)
    }

    @Test
    fun aPcWithANewAddress_isWaitedForThere() = runTest {
        viewModel.selectHost(desk)
        val moved = desk.copy(ip = "192.0.2.21")
        client.takesStreams = { it.hostIp == moved.ip }
        viewModel.wakeAndStart(moved, waker)
        advanceUntilIdle()
        assertEquals(moved.ip, client.lastConnectedConfig?.hostIp)
    }

    @Test
    fun signingOut_endsTheWait() = runTest {
        wakeUp()
        waker.signedIn.value = false
        muchLater()
        assertNull(wake)
        assertEquals(0, client.connects)
    }

    @Test
    fun closingTheLastPanel_endsTheWait() = runTest {
        wakeUp()
        viewModel.onLaunchScreen(shown = false)
        advanceTimeBy(3_000)
        muchLater()
        assertNull(wake)
        assertEquals(0, client.connects)
    }

    /** The window is gone, and with it everything that could end the start later. */
    @Test
    fun aWindowThatClosesDuringTheStart_endsIt() = runTest {
        client.keepsConnecting = true
        client.takesStreams = { true }
        val store = ViewModelStore().apply { put("stream", viewModel) }
        wakeUp()
        assertEquals(true, (wake as WakeState.Waiting).starting)
        store.clear()
        muchLater()
        assertEquals(1, client.disconnects)
    }

    @Test
    fun aWindowThatClosesWhileTheStartIsHandedOver_endsItOnceItLands() = runTest {
        val landing = CompletableDeferred<Unit>()
        client.connectGate = landing
        client.takesStreams = { true }
        val store = ViewModelStore().apply { put("stream", viewModel) }
        wakeUp()
        store.clear()
        runCurrent()
        assertEquals("there is nothing to end yet", 0, client.disconnects)
        landing.complete(Unit)
        advanceUntilIdle()
        assertEquals("it went through", 1, client.connects)
        assertEquals(StreamConnectionStatus.Disconnected, client.state.value.status)
    }

    @Test
    fun aWindowThatCloses_leavesTheStreamOfAnotherAlone() = runTest {
        client.keepsConnecting = true
        client.takesStreams = { true }
        val store = ViewModelStore().apply { put("stream", viewModel) }
        wakeUp()
        store.clear()
        client._state.value = StreamConnectionState(
            status = StreamConnectionStatus.Connected,
            session = StreamConfig(hostIp = desk.ip, start = 999),
        )
        muchLater()
        assertEquals(0, client.disconnects)
    }

    @Test
    fun aPanelThatOnlyMoves_keepsTheWait() = runTest {
        wakeUp()
        viewModel.onLaunchScreen(shown = false)
        advanceTimeBy(500)
        viewModel.onLaunchScreen(shown = true)
        muchLater()
        assertEquals(1, client.connects)
    }

    @Test
    fun startPressedDuringAWait_replacesIt() = runTest {
        wakeUp()
        viewModel.connect()
        muchLater()
        assertEquals(1, client.connects)
    }

    @Test
    fun wakePressedTwice_waitsOnce() = runTest {
        wakeUp()
        viewModel.wakeAndStart(desk, waker)
        runCurrent()
        client.takesStreams = { true }
        advanceUntilIdle()
        assertEquals(1, client.connects)
    }
}

/** Waits as a call does that blocks its thread: being cancelled does not end it. */
private suspend fun CompletableDeferred<Unit>.awaitDeaf() = withContext(NonCancellable) { await() }
