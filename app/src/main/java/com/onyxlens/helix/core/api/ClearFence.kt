package com.onyxlens.helix.core.api

import kotlin.coroutines.cancellation.CancellationException

/** Stops a request that started before a clear (sign out) from writing its reply afterwards. */
class ClearFence {
    private var clears = 0

    /** Take this when a request starts and give it to [publish]. */
    fun mark(): Int = synchronized(this) { clears }

    fun clear(reset: () -> Unit): Unit = synchronized(this) {
        clears++
        reset()
    }

    /** Runs [write] unless a clear came after [startedAt]; then the caller is cancelled, so it keeps no copy. */
    fun <T> publish(startedAt: Int, write: () -> T): T = synchronized(this) {
        if (clears != startedAt) throw CancellationException("Cleared")
        write()
    }
}
