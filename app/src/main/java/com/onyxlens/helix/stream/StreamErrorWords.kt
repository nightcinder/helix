package com.onyxlens.helix.stream

import com.onyxlens.helix.stream.nv.NvHttpException
import java.io.IOException
import javax.net.ssl.SSLException

/**
 * An error for the screen. The text of a network error holds the address and words for a programmer; it belongs in the
 * log. What the PC itself answered, and what Helix wrote about the way to it, is shown as it is.
 */
internal fun IOException.inWords(): String = when (this) {
    is NvHttpException, is StreamRouteException -> message
    is SSLException -> "The PC did not accept the secure connection."
    else -> null
} ?: "The PC did not answer."
