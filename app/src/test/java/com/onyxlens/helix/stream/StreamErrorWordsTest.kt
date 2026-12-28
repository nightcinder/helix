package com.onyxlens.helix.stream

import com.onyxlens.helix.core.model.StreamFailure
import com.onyxlens.helix.stream.nv.NvHttpException
import com.onyxlens.helix.stream.nv.NvNotPairedException
import com.onyxlens.helix.stream.nv.NvPairingUnknownException
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException

class StreamErrorWordsTest {

    @Test
    fun aNetworkError_neverShowsItsOwnText() {
        val address = "192.0.2.20"
        val silent = listOf(
            ConnectException("Failed to connect to /$address:47989"),
            SocketTimeoutException("failed to connect to /$address (port 47989) after 5000ms"),
            IOException("unexpected end of stream on http://$address:47989/..."),
        )
        silent.forEach { assertEquals("The PC did not answer.", it.inWords()) }
        assertEquals(
            "The PC did not accept the secure connection.",
            SSLHandshakeException("Hostname $address not verified").inWords(),
        )
    }

    @Test
    fun onlyAPcThatNeverSaidAWord_countsAsSilent() {
        val timeout = SocketTimeoutException("timeout")
        assertEquals(StreamFailure.NO_ANSWER, timeout.toFailure(answered = false))
        assertEquals(StreamFailure.NOT_READY, timeout.toFailure(answered = true))
        assertEquals("The PC stopped answering.", timeout.inWords(answered = true))
        for (answered in listOf(true, false)) {
            assertEquals(StreamFailure.NOT_READY, SSLHandshakeException("closed").toFailure(answered))
            val otherPc = SSLHandshakeException("no match").apply { initCause(CertificateException("no match")) }
            assertEquals("trying again does not help", StreamFailure.REFUSED, otherPc.toFailure(answered))
            assertEquals(StreamFailure.REFUSED, NvHttpException("Host is busy").toFailure(answered))
            assertEquals(StreamFailure.PAIRING_UNKNOWN, NvPairingUnknownException().toFailure(answered))
            assertEquals(StreamFailure.NOT_PAIRED, NvNotPairedException().toFailure(answered))
            assertEquals(StreamFailure.NOT_READY, NvHttpException("Host is busy", 503).toFailure(answered))
            val route = StreamRouteException(StreamFailure.TAILSCALE, "Tailscale is still starting.")
            assertEquals(StreamFailure.TAILSCALE, route.toFailure(answered))
        }
    }

    @Test
    fun whatThePcOrHelixSaid_isShown() {
        assertEquals("Host is not paired", NvHttpException("Host is not paired").inWords())
        val route = StreamRouteException(StreamFailure.TAILSCALE, "Tailscale is still starting.")
        assertEquals("Tailscale is still starting.", route.inWords())
    }
}
