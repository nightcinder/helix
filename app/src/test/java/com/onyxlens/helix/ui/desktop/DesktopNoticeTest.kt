package com.onyxlens.helix.ui.desktop

import com.onyxlens.helix.core.model.DesktopFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopNoticeTest {
    @Test
    fun signedOut_usesTheExistingSignInAgainMessage() {
        val notice = desktopNotice(DesktopFailure(DesktopFailure.Kind.SIGNED_OUT))
        assertEquals("Sign in again", notice.title)
        assertEquals("Sign in to Termix again, then try again.", notice.detail)
        assertEquals(DesktopNoticeAction.SIGN_IN_AGAIN, notice.action)
    }

    @Test
    fun rendererDeath_offersReload() {
        val notice = desktopNotice(DesktopFailure(DesktopFailure.Kind.RENDERER_DIED))
        assertEquals(DesktopNoticeAction.RELOAD, notice.action)
        assertEquals("The desktop stopped", notice.title)
    }

    @Test
    fun pageSocketAndRouteFailures_offerRetryWithTheirReason() {
        listOf(
            DesktopFailure(DesktopFailure.Kind.UNREACHABLE, "Off-LAN access requires Tailscale."),
            DesktopFailure(DesktopFailure.Kind.PAGE_FAILED, "The desktop page did not load."),
            DesktopFailure(DesktopFailure.Kind.CONNECTION_LOST, "The desktop connection closed."),
            DesktopFailure(DesktopFailure.Kind.SESSION_ENDED, "This desktop session has ended."),
            DesktopFailure(DesktopFailure.Kind.REFUSED, "The desktop host refused its saved login."),
        ).forEach { failure ->
            val notice = desktopNotice(failure)
            assertEquals(DesktopNoticeAction.RETRY, notice.action)
            assertEquals(failure.detail, notice.detail)
            assertTrue(notice.title.isNotBlank())
        }
    }
}
