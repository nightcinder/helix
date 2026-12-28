package com.onyxlens.helix.selkies

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class SelkiesTimeoutsTest {
    @Test
    fun productionTimeouts_outlastThePluginDeadlinesAndShareNoTermixDefaultChange() {
        assertTrue(SelkiesTimeouts.LAUNCH_MS >= 90_000L)
        assertTrue(SelkiesTimeouts.CLOSE_MS > 30_000L)
        assertTrue(SelkiesTimeouts.PROXY_IO_MS > 30_000L)
        assertTrue(SelkiesTimeouts.WEBSOCKET_OPEN_MS > 30_000L)
        assertTrue(SelkiesTimeouts.WEBSOCKET_OPEN_MS < SelkiesTimeouts.PROXY_IO_MS)

        val base = OkHttpClient.Builder().readTimeout(10, TimeUnit.SECONDS).build()
        val proxy = SelkiesTimeouts.proxyClient(base)
        assertTrue(proxy.connectTimeoutMillis > 30_000)
        assertTrue(proxy.readTimeoutMillis > 30_000)
        assertTrue(proxy.writeTimeoutMillis > 30_000)
        assertEquals(0, proxy.callTimeoutMillis)
        assertFalse(proxy.followRedirects)
        assertFalse(proxy.followSslRedirects)
        assertEquals(10_000, base.readTimeoutMillis)
    }
}
