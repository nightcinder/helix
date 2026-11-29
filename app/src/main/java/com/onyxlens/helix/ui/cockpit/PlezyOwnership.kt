package com.onyxlens.helix.ui.cockpit

/**
 * Tracks which placement currently owns the shared Plezy engine. Pure Kotlin so the rules are unit-testable.
 *
 * A placement [claim]s a token when it attaches. Only the holder of the latest token may tear down shared engine
 * state; a stale holder's [release] returns false and must leave the engine alone.
 */
class PlezyOwnership {
    private var generation = 0L
    private var current = NONE

    /** Becomes the owner and returns the new token; the previous owner (if any) is now stale. */
    @Synchronized
    fun claim(): Long {
        generation += 1
        current = generation
        return current
    }

    @Synchronized
    fun isOwner(token: Long): Boolean = token != NONE && token == current

    /** Returns true if [token] was the owner (and clears ownership); false if it was already stale. */
    @Synchronized
    fun release(token: Long): Boolean {
        if (!isOwner(token)) return false
        current = NONE
        return true
    }

    private companion object {
        const val NONE = 0L
    }
}
