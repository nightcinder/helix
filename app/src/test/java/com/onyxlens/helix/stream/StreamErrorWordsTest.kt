package com.onyxlens.helix.stream

import com.onyxlens.helix.core.model.StreamFailure
import com.onyxlens.helix.stream.nv.NvHttpException
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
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
    fun whatThePcOrHelixSaid_isShown() {
        assertEquals("Host is not paired", NvHttpException("Host is not paired").inWords())
        val route = StreamRouteException(StreamFailure.TAILSCALE, "Tailscale is still starting.")
        assertEquals("Tailscale is still starting.", route.inWords())
    }
}
