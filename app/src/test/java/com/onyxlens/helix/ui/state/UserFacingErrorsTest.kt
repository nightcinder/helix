package com.onyxlens.helix.ui.state

import com.onyxlens.helix.core.model.TermixApiException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Only two cases get rewritten copy: a Termix base URL that is not configured yet, and a reply Helix could not
 * parse. Everything else keeps its own message so nothing is hidden from the owner.
 */
class UserFacingErrorsTest {

    @Test
    fun nullStaysNull() {
        assertNull(userFacingErrorMessage(null))
    }

    @Test
    fun notConfiguredBecomesActionableCopy() {
        val message = userFacingErrorMessage(TermixApiException.NotConfigured())
        assertEquals("Connect to Termix in Settings to load hosts and files", message)
    }

    @Test
    fun parseErrorPointsAtTheUrl() {
        val message = userFacingErrorMessage(TermixApiException.ParseError("bad json"))
        assertEquals("Termix sent a reply Helix could not read. Check the Termix URL in Settings", message)
    }

    @Test
    fun otherErrorsKeepTheirOwnMessage() {
        assertEquals("boom", userFacingErrorMessage(TermixApiException.NetworkError("boom")))
        assertEquals("plain", userFacingErrorMessage(IllegalStateException("plain")))
    }
}
