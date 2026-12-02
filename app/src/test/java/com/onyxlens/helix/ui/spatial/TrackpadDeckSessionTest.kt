package com.onyxlens.helix.ui.spatial

import com.onyxlens.helix.core.spatial.WorkspaceDisplayBackend
import com.onyxlens.helix.ui.state.SpatialUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackpadDeckSessionTest {

    private fun glassesAttached(
        epoch: Long = 0L,
        viaUsb: Boolean = false,
        presentationActive: Boolean = false,
    ) = SpatialUiState(
        displayBackend = WorkspaceDisplayBackend.Urxr3Dof(
            vendorName = "URXR",
            viaUsb = viaUsb,
            displayId = if (viaUsb) null else 37,
            displayName = if (viaUsb) null else "URXR ONE",
        ),
        glassesSessionEpoch = epoch,
        urxrPresentationActive = presentationActive,
    )

    @Test
    fun deck_showsByDefaultWhileGlassesAttached() {
        assertTrue(shouldShowTrackpadDeck(glassesAttached(), dismissedSessionKey = null))
        assertTrue(shouldShowTrackpadDeck(glassesAttached(viaUsb = true), dismissedSessionKey = null))
    }

    @Test
    fun deck_hiddenWhenNoGlasses() {
        assertFalse(shouldShowTrackpadDeck(SpatialUiState(), dismissedSessionKey = null))
        assertNull(trackpadDeckSessionKey(SpatialUiState()))
    }

    @Test
    fun deck_staysBackedOutForTheSameSession() {
        val state = glassesAttached(epoch = 1L, presentationActive = true)
        val dismissed = trackpadDeckSessionKey(state)

        assertFalse(shouldShowTrackpadDeck(state, dismissedSessionKey = dismissed))
        // Recomposition / unrelated state changes keep the same session key.
        assertFalse(
            shouldShowTrackpadDeck(
                state.copy(urxrPresentationActive = true),
                dismissedSessionKey = dismissed,
            ),
        )
    }

    @Test
    fun deck_returnsOnReattach() {
        // Session 1: glasses up, owner backs out.
        val attached = glassesAttached(epoch = 1L, presentationActive = true)
        val dismissed = trackpadDeckSessionKey(attached)

        // Detach: backend goes back to 2D and the epoch advances.
        val detachedEpoch = nextGlassesSessionEpoch(
            currentEpoch = attached.glassesSessionEpoch,
            wasGlasses = true,
            isGlasses = false,
        )
        val detached = SpatialUiState(glassesSessionEpoch = detachedEpoch)
        assertNull(trackpadDeckSessionKey(detached))
        assertFalse(shouldShowTrackpadDeck(detached, dismissedSessionKey = dismissed))

        // Reattach: new epoch, same display id -> new key -> deck is back.
        val reattachedEpoch = nextGlassesSessionEpoch(
            currentEpoch = detachedEpoch,
            wasGlasses = false,
            isGlasses = true,
        )
        val reattached = attached.copy(glassesSessionEpoch = reattachedEpoch)
        assertNotEquals(dismissed, trackpadDeckSessionKey(reattached))
        assertTrue(shouldShowTrackpadDeck(reattached, dismissedSessionKey = dismissed))
    }

    @Test
    fun deck_returnsWhenPresentationComesUp() {
        // Deck dismissed while the glasses were attached but not yet presenting.
        val prePresentation = glassesAttached(epoch = 1L, presentationActive = false)
        val dismissed = trackpadDeckSessionKey(prePresentation)

        val epoch = nextGlassesSessionEpoch(
            currentEpoch = prePresentation.glassesSessionEpoch,
            wasGlasses = true,
            isGlasses = true,
            presentationWasActive = false,
            presentationIsActive = true,
        )
        assertEquals(2L, epoch)
        assertTrue(
            shouldShowTrackpadDeck(
                prePresentation.copy(glassesSessionEpoch = epoch, urxrPresentationActive = true),
                dismissedSessionKey = dismissed,
            ),
        )
    }

    @Test
    fun epoch_doesNotAdvanceOnRepeatedProbes() {
        assertEquals(3L, nextGlassesSessionEpoch(3L, wasGlasses = true, isGlasses = true))
        assertEquals(
            3L,
            nextGlassesSessionEpoch(
                3L,
                wasGlasses = true,
                isGlasses = true,
                presentationWasActive = true,
                presentationIsActive = true,
            ),
        )
    }
}
