package com.onyxlens.helix.api

import com.onyxlens.helix.core.model.TermixApiException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
