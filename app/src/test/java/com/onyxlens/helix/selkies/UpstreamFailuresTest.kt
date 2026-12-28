package com.onyxlens.helix.selkies

import com.onyxlens.helix.core.model.DesktopFailure
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException

class UpstreamFailuresTest {
    private val wsUrl = "https://termix.example.com/plugin-ws/selkies/stream?t=token&p=websockets"

    private fun response(code: Int, location: String? = null): Response {
        val builder = Response.Builder()
            .request(Request.Builder().url(wsUrl).build())
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("status")
        location?.let { builder.header("Location", it) }
        return builder.build()
    }

    @Test
    fun authRedirects_areRecognizedAndMapToSignedOut() {
        val request = Request.Builder().url(wsUrl).build()
        assertFalse(UpstreamFailures.isAuthRedirect({ false }, request.url, null))
        assertFalse(UpstreamFailures.isAuthRedirect({ false }, request.url, ""))
        assertTrue(UpstreamFailures.isAuthRedirect({ false }, request.url, "https://auth.example.com/login"))
        assertTrue(UpstreamFailures.isAuthRedirect({ false }, request.url, "/outpost.goauthentik.io/start"))
        assertTrue(UpstreamFailures.isAuthRedirect({ true }, request.url, "https://termix.example.com/login"))
        assertFalse(UpstreamFailures.isAuthRedirect({ false }, request.url, "https://termix.example.com/other"))

        assertEquals(
            DesktopFailure.Kind.SIGNED_OUT,
            UpstreamFailures.webSocketFailure({ false }, request.url, IOException(), response(401)).kind,
        )
        assertEquals(
            DesktopFailure.Kind.SIGNED_OUT,
            UpstreamFailures.webSocketFailure({ false }, request.url, IOException(), response(403)).kind,
        )
        assertEquals(
            DesktopFailure.Kind.SIGNED_OUT,
            UpstreamFailures.webSocketFailure(
                { false },
                request.url,
                IOException(),
                response(302, "https://auth.example.com/login"),
            ).kind,
        )
    }

    @Test
    fun notFound_mapsToSessionEnded() {
        val request = Request.Builder().url(wsUrl).build()
        val failure = UpstreamFailures.webSocketFailure({ false }, request.url, IOException(), response(404))
        assertEquals(DesktopFailure.Kind.SESSION_ENDED, failure.kind)
        assertEquals("This desktop session has ended.", failure.detail)
    }

    @Test
    fun gatewayFailures_mapToUnreachable() {
        val request = Request.Builder().url(wsUrl).build()
        for (code in listOf(502, 504, 521, 522, 523)) {
            val failure = UpstreamFailures.webSocketFailure({ false }, request.url, IOException(), response(code))
            assertEquals(DesktopFailure.Kind.UNREACHABLE, failure.kind)
            assertEquals("The desktop host did not answer.", failure.detail)
        }
    }

    @Test
    fun networkAndUnknownFailures_mapToUnreachableOrConnectionLost() {
        val request = Request.Builder().url(wsUrl).build()
        val timeout = UpstreamFailures.webSocketFailure(
            { false },
            request.url,
            SocketTimeoutException("timeout"),
            null,
        )
        assertEquals(DesktopFailure.Kind.UNREACHABLE, timeout.kind)
        assertEquals("Termix did not answer in time", timeout.detail)

        val refused = UpstreamFailures.webSocketFailure(
            { false },
            request.url,
            ConnectException("refused"),
            null,
        )
        assertEquals(DesktopFailure.Kind.UNREACHABLE, refused.kind)
        assertEquals("Could not reach Termix", refused.detail)

        val odd = UpstreamFailures.webSocketFailure({ false }, request.url, IllegalStateException("odd"), null)
        assertEquals(DesktopFailure.Kind.CONNECTION_LOST, odd.kind)
    }
}
