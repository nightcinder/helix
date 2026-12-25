package com.onyxlens.helix.ui.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * The glasses Presentation window is deliberately kept attached while signed out (that stability is the crash fix),
 * so the access rule lives in the content. This test pins it: cockpit panels may only render for a signed-in session.
 */
class UrxrPresentationContentTest {

    @Test
    fun onlyAuthenticatedRendersCockpit() {
        assertEquals(
            UrxrPresentationContent.SIGNED_OUT,
            urxrPresentationContent(isAuthenticated = false),
        )
        assertNotEquals(
            UrxrPresentationContent.COCKPIT,
            urxrPresentationContent(isAuthenticated = false),
        )
        assertEquals(
            UrxrPresentationContent.COCKPIT,
            urxrPresentationContent(isAuthenticated = true),
        )
    }
}
