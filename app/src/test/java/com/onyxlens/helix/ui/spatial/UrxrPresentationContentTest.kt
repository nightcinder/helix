package com.onyxlens.helix.ui.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * The glasses Presentation window is deliberately kept attached while the phone is locked or signed out
 * (that stability is the crash fix), so the access rule lives in the content. This test pins it: cockpit
 * panels may only render for an authenticated, unlocked session.
 */
class UrxrPresentationContentTest {

    private data class Case(
        val isAuthenticated: Boolean,
        val isLocked: Boolean,
        val expected: UrxrPresentationContent,
    )

    @Test
    fun onlyAuthenticatedAndUnlockedRendersCockpit() {
        val allCombinations = listOf(
            Case(isAuthenticated = false, isLocked = false, expected = UrxrPresentationContent.SIGNED_OUT),
            Case(isAuthenticated = false, isLocked = true, expected = UrxrPresentationContent.SIGNED_OUT),
            Case(isAuthenticated = true, isLocked = true, expected = UrxrPresentationContent.LOCKED),
            Case(isAuthenticated = true, isLocked = false, expected = UrxrPresentationContent.COCKPIT),
        )

        allCombinations.forEach { case ->
            val content = urxrPresentationContent(
                isAuthenticated = case.isAuthenticated,
                isLocked = case.isLocked,
            )
            assertEquals(
                "authenticated=${case.isAuthenticated} locked=${case.isLocked} must render ${case.expected}",
                case.expected,
                content,
            )
            if (!case.isAuthenticated || case.isLocked) {
                assertNotEquals(
                    "cockpit panels must never render on the glasses while signed out or locked",
                    UrxrPresentationContent.COCKPIT,
                    content,
                )
            }
        }
    }

    @Test
    fun lockedSignedInShowsLockPanelNotSignedOutPanel() {
        // Locking is not signing out: the glasses must ask for the phone unlock, not a new sign-in.
        assertEquals(
            UrxrPresentationContent.LOCKED,
            urxrPresentationContent(isAuthenticated = true, isLocked = true),
        )
    }
}
