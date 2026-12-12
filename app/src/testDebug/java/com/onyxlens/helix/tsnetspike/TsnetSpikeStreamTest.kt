package com.onyxlens.helix.tsnetspike

import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.stream.nv.NvGateway
import com.onyxlens.helix.stream.nv.NvLaunch
import com.onyxlens.helix.stream.nv.PairResult
import com.onyxlens.helix.stream.nv.PairingCheck
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TsnetSpikeStreamTest {
    @Test
    fun startAfterTeardownBindsPairingPortsBeforeContactingHost() = runTest {
        val host = PairedHost()
        val stream = TsnetSpikeStream(MutableStateFlow(SpikeUi()), host)
        val bindPairingPorts = { host.pairingPortsBound = true }
        bindPairingPorts() // The first attempt starts with the original node poll's bindings.
        stream.requestLaunch(bindPairingPorts)
        host.pairingPortsBound = false // Teardown closes the previous attempt's forwards.

        stream.requestLaunch(bindPairingPorts)

        assertEquals(2, host.launches)
    }

    private class PairedHost : NvGateway {
        var pairingPortsBound = false
        var launches = 0
            private set

        override suspend fun checkPairing(host: String): PairingCheck {
            assertTrue("Pairing ports must be bound before serverinfo", pairingPortsBound)
            return PairingCheck.Paired
        }

        override suspend fun launch(host: String, config: StreamConfig, launchQueryParams: String): NvLaunch {
            launches++
            return NvLaunch(host, "rtsp://127.0.0.1:48010", "", "", 0, byteArrayOf(), 0, config.appTitle, false)
        }

        override suspend fun pair(host: String, pin: String): PairResult = error("Already paired")

        override suspend fun forgetPairing(host: String) = error("Pairing should survive a stop")
    }
}
