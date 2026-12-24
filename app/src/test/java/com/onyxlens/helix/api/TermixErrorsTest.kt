package com.onyxlens.helix.api

import com.onyxlens.helix.core.model.TermixApiException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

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
        val messages = listOf(
            ConnectException("Failed to connect to termix.example.com/192.0.2.1:443"),
            UnknownHostException("Unable to resolve host \"termix.example.com\""),
            SocketTimeoutException("timeout"),
            IOException(),
        ).map { termixNetworkError(it).message }
        assertEquals(
            listOf(NOT_REACHED, NOT_REACHED, "Termix did not answer in time", NOT_REACHED),
            messages,
        )
        val ours = IOException("Sign in to Tailscale, then try again.")
        assertEquals("Sign in to Tailscale, then try again.", termixNetworkError(ours).message)
        assertSame(ours, termixNetworkError(ours).cause)
    }
}

private const val NOT_REACHED = "Could not reach Termix"
