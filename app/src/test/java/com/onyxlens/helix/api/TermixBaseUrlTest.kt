package com.onyxlens.helix.api

import com.onyxlens.helix.core.model.TermixApiException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * The fresh-install case: `HELIX_TERMIX_URL` is blank and no URL was entered on the sign-in screen. OkHttp used
 * to throw `Expected URL scheme 'http' or 'https' but no scheme was found for /host/...` and that text reached
 * the error banner. Every Termix client now checks here first.
 */
class TermixBaseUrlTest {

    @Test
    fun blankIsNotConfigured() {
        assertNull(absoluteTermixBaseUrlOrNull(""))
        assertNull(absoluteTermixBaseUrlOrNull("   "))
    }

    @Test
    fun relativePathIsNotConfigured() {
        assertNull(absoluteTermixBaseUrlOrNull("/host/db/host"))
        assertNull(absoluteTermixBaseUrlOrNull("termix.example.com"))
    }

    @Test
    fun absoluteUrlsAreAccepted() {
        assertEquals("https://termix.example.com", absoluteTermixBaseUrlOrNull("https://termix.example.com"))
        assertEquals("http://192.0.2.157:8443", absoluteTermixBaseUrlOrNull("  http://192.0.2.157:8443/  "))
    }

    @Test
    fun requireReturnsTheBaseOrThrowsTypedFailure() {
        assertEquals("https://termix.example.com", requireTermixBaseUrl("https://termix.example.com/"))
        assertThrows(TermixApiException.NotConfigured::class.java) { requireTermixBaseUrl("") }
        assertThrows(TermixApiException.NotConfigured::class.java) { requireTermixBaseUrl("/host/db/host") }
    }
}
