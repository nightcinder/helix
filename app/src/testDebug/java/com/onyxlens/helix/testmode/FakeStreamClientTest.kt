package com.onyxlens.helix.testmode

import com.onyxlens.helix.core.model.AppDiscovery
import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamFailure
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.stream.PcAnswer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every fake host shows the launch state that it is there for. */
@OptIn(ExperimentalCoroutinesApi::class)
class FakeStreamClientTest {

    private fun host(name: String): TermixHost = TestFixtures.hosts.first { it.name == name }

    private fun configFor(name: String) = StreamConfig(hostIp = host(name).ip)

    @Test
    fun coreStarts() = runTest {
        val client = FakeStreamClient(this)
        client.connect(configFor("core"))
        runCurrent()
        assertEquals(StreamConnectionStatus.Connecting, client.state.value.status)
        advanceUntilIdle()
        assertEquals(StreamConnectionStatus.Connected, client.state.value.status)
        client.disconnect()
        assertEquals(StreamConnectionStatus.Disconnected, client.state.value.status)
    }

    @Test
    fun theGameOfCoreBreaksOffAndComesBack() = runTest {
        val client = FakeStreamClient(this)
        client.connect(configFor("core").copy(appId = 2))
        testScheduler.advanceTimeBy(13_000)
        assertEquals(StreamConnectionStatus.Reconnecting, client.state.value.status)
        assertEquals(1, client.state.value.reconnectTry)
        advanceUntilIdle()
        assertEquals(StreamConnectionStatus.Connected, client.state.value.status)
        assertEquals(0, client.state.value.reconnectTry)
    }

    @Test
    fun nasPairsFirstAndCanBeCancelled() = runTest {
        val client = FakeStreamClient(this)
        assertEquals(AppDiscovery.Unpaired, client.discoverApps(configFor("nas")))
        client.connect(configFor("nas"))
        testScheduler.advanceTimeBy(2_000)
        assertEquals(StreamConnectionStatus.Pairing, client.state.value.status)
        assertNotNull(client.state.value.pairingPin)
        client.cancelPairing()
        advanceUntilIdle()
        assertEquals(StreamConnectionStatus.NotPaired, client.state.value.status)

        client.connect(configFor("nas"))
        advanceUntilIdle()
        assertEquals(StreamConnectionStatus.Connected, client.state.value.status)
        assertTrue(client.discoverApps(configFor("nas")) is AppDiscovery.Loaded)
    }

    @Test
    fun labHasAGameOpen() = runTest {
        val client = FakeStreamClient(this)
        client.connect(configFor("lab"))
        advanceUntilIdle()
        assertEquals(StreamFailure.REFUSED, client.state.value.failure)
        client.connect(configFor("lab").copy(replaceRunningApp = true))
        advanceUntilIdle()
        assertEquals(StreamConnectionStatus.Connected, client.state.value.status)
    }

    @Test
    fun aHostThatIsOffDoesNotAnswer() = runTest {
        val client = FakeStreamClient(this)
        client.connect(configFor("edge"))
        advanceUntilIdle()
        assertEquals(StreamFailure.NO_ANSWER, client.state.value.failure)
        assertEquals(PcAnswer.Silent, client.ask(configFor("edge")))
    }

    @Test
    fun desktopWakesUpWhileSomebodyWaitsForIt() = runTest {
        val client = FakeStreamClient(this)
        client.connect(configFor("desktop"))
        advanceUntilIdle()
        assertEquals(StreamFailure.NO_ANSWER, client.state.value.failure)
        assertEquals(listOf(false, false, false, true), List(4) { client.ask(configFor("desktop")) == PcAnswer.Ready })
        assertEquals(PcAnswer.Ready, client.ask(configFor("core")))
    }
}
