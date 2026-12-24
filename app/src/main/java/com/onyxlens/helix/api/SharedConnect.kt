package com.onyxlens.helix.api

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One connect at a time. A caller that arrives while another connects waits for it and shares its outcome, a
 * failure included: a host that is off should not cost every caller its own timeout. When the caller that
 * connects is cancelled, the next one connects itself.
 */
internal class SharedConnect {
    private val lock = Mutex()

    @Volatile
    private var finished = 0
    private var failure: Throwable? = null

    /** [ready] gives the session that can be used as it is, or null. */
    suspend fun <T : Any> session(ready: () -> T?, connect: suspend () -> T): T {
        val before = finished
        return lock.withLock { ready() ?: connectOrShare(finished != before, connect) }
    }

    @Suppress("TooGenericExceptionCaught") // Whatever stopped the connect stopped it for the callers that wait too.
    private suspend fun <T> connectOrShare(waited: Boolean, connect: suspend () -> T): T {
        if (waited) failure?.let { throw it }
        failure = null
        try {
            return connect()
        } catch (e: Throwable) {
            if (e !is CancellationException) failure = e
            throw e
        } finally {
            finished++
        }
    }
}
