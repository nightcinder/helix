package com.onyxlens.helix.ui.stream

import com.onyxlens.helix.core.model.StreamConnectionStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class StreamHeroCopyTest {

    private fun copy(
        status: StreamConnectionStatus,
        host: String? = "desk",
        app: String? = "Desktop",
        stage: String? = null,
        error: String? = null,
        reauthenticating: Boolean = false,
        needsPairing: Boolean = false,
    ) = streamHeroCopy(status, host, app, stage, error, reauthenticating, needsPairing)

    @Test
    fun disconnected_withoutHost_asksForAHost() {
        val c = copy(StreamConnectionStatus.Disconnected, host = null)
        assertEquals("Choose a host", c.title)
        assertNull(c.primaryLabel)
    }

    @Test
    fun disconnected_blankHostCountsAsNoHost() {
        assertEquals("Choose a host", copy(StreamConnectionStatus.Disconnected, host = "  ").title)
    }

    @Test
    fun disconnected_ready_namesHostAndAppWithoutMarketingText() {
        val c = copy(StreamConnectionStatus.Disconnected)
        assertEquals("desk · Desktop", c.title)
        assertEquals("Start stream", c.primaryLabel)
        assertFalse(c.title.contains("Ultra-Low Latency"))
    }

    @Test
    fun disconnected_blankAppDropsTheSeparator() {
        assertEquals("desk", copy(StreamConnectionStatus.Disconnected, app = "").title)
    }

    @Test
    fun notPaired_primaryPairsFirst() {
        assertEquals("Pair and start", copy(StreamConnectionStatus.NotPaired).primaryLabel)
        assertEquals("Pair and start", copy(StreamConnectionStatus.Disconnected, needsPairing = true).primaryLabel)
    }

    @Test
    fun pairing_namesTheHostAndHasNoPrimary() {
        val c = copy(StreamConnectionStatus.Pairing)
        assertEquals("Enter this PIN in Sunshine on desk", c.title)
        assertNull(c.primaryLabel)
    }

    @Test
    fun connecting_showsTheStageOrFallsBack() {
        assertEquals("Negotiating codec...", copy(StreamConnectionStatus.Connecting, stage = "Negotiating codec...").title)
        assertEquals("Connecting to desk", copy(StreamConnectionStatus.Connecting, stage = null).title)
    }

    @Test
    fun dataExpired_signsInAgainOrShowsProgress() {
        val expired = copy(StreamConnectionStatus.DataExpired)
        assertEquals("Sign in again to stream", expired.title)
        assertEquals("Retry", expired.primaryLabel)
        val busy = copy(StreamConnectionStatus.DataExpired, reauthenticating = true)
        assertEquals("Signing in...", busy.title)
        assertNull(busy.primaryLabel)
    }

    @Test
    fun error_mapsKnownFailuresAndPassesUnknownThrough() {
        assertEquals("desk refused the connection", copy(StreamConnectionStatus.Error, error = "Connection refused").title)
        assertEquals("desk did not respond", copy(StreamConnectionStatus.Error, error = "SocketTimeoutException: timeout").title)
        assertEquals("Cannot find desk", copy(StreamConnectionStatus.Error, error = "UnknownHostException: desk").title)
        assertEquals("Cannot reach desk", copy(StreamConnectionStatus.Error, error = "Network is unreachable").title)
        assertEquals("Codec not supported", copy(StreamConnectionStatus.Error, error = "Codec not supported").title)
        assertEquals("Retry", copy(StreamConnectionStatus.Error, error = "x").primaryLabel)
    }

    @Test
    fun error_blankMessageStillSaysSomething() {
        assertEquals("Stream failed", copy(StreamConnectionStatus.Error, error = null).title)
        assertEquals("The host refused the connection", mapStreamError("refused", null))
    }

    @Test
    fun error_usesOnlyTheFirstLineOfMultilineText() {
        assertEquals("Boom", mapStreamError("Boom\n\tat Foo.bar(Foo.kt:1)", "desk"))
    }
}
