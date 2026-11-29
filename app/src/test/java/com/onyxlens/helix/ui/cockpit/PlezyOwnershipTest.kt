package com.onyxlens.helix.ui.cockpit

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlezyOwnershipTest {
    @Test
    fun newClaimMakesOldOwnerStale() {
        val o = PlezyOwnership()
        val a = o.claim()
        val b = o.claim()
        assertFalse(o.isOwner(a))
        assertTrue(o.isOwner(b))
    }

    @Test
    fun staleReleaseDoesNotClearCurrentOwner() {
        val o = PlezyOwnership()
        val a = o.claim()
        val b = o.claim()
        assertFalse(o.release(a))
        assertTrue(o.isOwner(b))
    }

    @Test
    fun ownerReleaseClearsOwnership() {
        val o = PlezyOwnership()
        val a = o.claim()
        assertTrue(o.release(a))
        assertFalse(o.isOwner(a))
        assertFalse(o.release(a))
    }

    @Test
    fun unclaimedTokenIsNeverOwner() {
        val o = PlezyOwnership()
        assertFalse(o.isOwner(0L))
    }
}
