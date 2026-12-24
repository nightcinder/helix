package com.onyxlens.helix.core.stream

import java.util.concurrent.atomic.AtomicLong

/**
 * Numbers for [com.onyxlens.helix.core.model.StreamConfig.start]. All windows share one stream client, and by its
 * number a window tells the session it asked for from every other one, also from an earlier one of its own.
 */
internal object StreamStarts {
    private val last = AtomicLong()

    fun next(): Long = last.incrementAndGet()
}
