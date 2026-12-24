package com.onyxlens.helix.api

import com.onyxlens.helix.core.model.TermixApiException
import com.onyxlens.helix.tailnet.HomeRouteRouter
import com.onyxlens.helix.tailnet.HomeRouteUnavailableException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.net.UnknownServiceException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

class TermixErrorsTest {

    private fun isStale(status: Int, body: String?): Boolean =
        TermixApiException.HttpError(httpStatus = status, responseBody = body).isStaleSessionError()

    @Test
    fun everyWayTermixSaysTheSessionIsGone_isStale() {
        assertTrue("docker", isStale(400, """{"error":"SSH session not found or not connected"}"""))
        assertTrue("files", isStale(400, """{"error":"SSH connection not established"}"""))
        assertTrue("copy to another host", isStale(400, """{"error":"SSH session not connected"}"""))
        assertTrue("dropped while listing", isStale(503, """{"error":"Gone","disconnected":true}"""))
        assertTrue("dropped while saving", isStale(500, """{"error":"SSH session disconnected"}"""))
        assertTrue("dropped before the command", isStale(500, """{"success":false,"error":"Not connected"}"""))
        assertTrue("dropped while reading", isStale(500, """{"error":"Cannot check file size: Not connected"}"""))
        assertTrue("dropped while reading", isStale(500, """{"error":"Command failed: Not connected"}"""))
        assertTrue("dropped before saving", isStale(500, """{"error":"Write failed: Not connected"}"""))
    }

    @Test
    fun otherFailures_areNotStale() {
        assertFalse(isStale(500, """{"error":"Error response from daemon: Not connected"}"""))
        assertFalse(isStale(500, """{"error":"web-1: network not connected","output":"SSH session disconnected"}"""))
        assertFalse(isStale(404, """{"error":"Folder not found","fileNotFound":true}"""))
        assertFalse(isStale(400, """{"error":"Connection pending authentication","code":"AUTH_PENDING"}"""))
        assertFalse(isStale(403, """{"error":"Session access denied"}"""))
        assertFalse(isStale(502, "<html>SSH session not connected</html>"))
        assertFalse(isStale(400, """["SSH session not connected"]"""))
        assertFalse(isStale(400, """{"error":{"message":"SSH session not connected"},"disconnected":"yes"}"""))
        assertFalse(isStale(400, ""))
        assertFalse(isStale(400, null))
        assertFalse(TermixApiException.NetworkError("Not connected").isStaleSessionError())
    }

    @Test
    fun aRefusal_saysWhatTermixSaid() {
        val refused = termixHttpError(403, """{"error":"Docker is off","code":"DOCKER_DISABLED","connectionLogs":[]}""")
        assertEquals("Docker is off", refused.message)
        assertEquals("DOCKER_DISABLED", refused.errorCode)
        assertEquals(403, refused.httpStatus)
        assertTrue("the reply is kept for the checks", refused.responseBody.orEmpty().contains("connectionLogs"))

        assertEquals("Timed out", termixHttpError(500, """{"success":false,"message":"Timed out"}""").message)
        assertEquals("Port in use", termixHttpError(500, """{"error":" Port in use\n","message":"Failed"}""").message)
        assertEquals("Failed", termixHttpError(500, """{"error":"","message":"Failed"}""").message)
    }

    @Test
    fun aRefusalWithoutWords_hasNoJsonOrPage() {
        val bodies = listOf(
            "", "<html>Bad gateway</html>", "{}", "[]", "null", "\"text\"", "{\"error\":", """{"error":{"a":1}}""",
            """{"error":null,"message":true}""", """{"needsSudo":true,"path":"/srv"}""",
        )
        bodies.forEach { assertEquals(it, "Termix answered with HTTP 502", termixHttpError(502, it).message) }
    }

    @Test
    fun aFailedConnection_namesNoAddress() {
        val expected = mapOf(
            ConnectException("Failed to connect to $HOST/192.0.2.1:443") to NOT_REACHED,
            NoRouteToHostException("No route to $HOST") to NOT_REACHED,
            UnknownHostException("Unable to resolve host \"$HOST\"") to NOT_REACHED,
            SocketTimeoutException("failed to connect to $HOST/192.0.2.1 after 10000ms") to TOO_LATE,
            InterruptedIOException("timeout") to TOO_LATE,
            SSLPeerUnverifiedException("Hostname $HOST not verified: certificate: sha256/x") to NOT_SECURE,
            SSLHandshakeException("Trust anchor for $HOST not found") to NOT_SECURE,
            IOException("unexpected end of stream on https://$HOST/...") to FAILED,
            UnknownServiceException("CLEARTEXT communication to $HOST not permitted") to FAILED,
            SocketException("Connection reset by $HOST") to FAILED,
            IOException() to FAILED,
        )
        expected.forEach { (error, words) -> assertEquals("$error", words, termixNetworkError(error).message) }
    }

    @Test
    fun helixOwnWords_stayAsTheyAre() {
        listOf("Sign in to Tailscale, then try again.", HomeRouteRouter.CLEARTEXT_REJECTED_MESSAGE).forEach {
            val ours = HomeRouteUnavailableException(it)
            assertEquals(it, termixNetworkError(ours).message)
            assertSame(ours, termixNetworkError(ours).cause)
        }
    }
}

private const val HOST = "termix.example.com"
private const val NOT_REACHED = "Could not reach Termix"
private const val TOO_LATE = "Termix did not answer in time"
private const val NOT_SECURE = "Could not make a secure connection to Termix"
private const val FAILED = "The connection to Termix failed"
