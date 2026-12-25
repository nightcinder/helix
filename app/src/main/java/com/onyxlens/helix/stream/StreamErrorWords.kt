package com.onyxlens.helix.stream

import com.onyxlens.helix.core.model.StreamFailure
import com.onyxlens.helix.stream.nv.NvHttpException
import java.io.IOException
import javax.net.ssl.SSLException

/**
 * An error for the screen. The text of a network error holds the address and words for a programmer; it belongs in the
 * log. What the PC itself answered, and what Helix wrote about the way to it, is shown as it is. [answered] is true
 * when the PC has answered before in the same try.
 */
internal fun IOException.inWords(answered: Boolean = false): String = when (this) {
    is NvHttpException, is StreamRouteException -> message
    is SSLException -> "The PC did not accept the secure connection."
    else -> null
} ?: if (answered) "The PC stopped answering." else "The PC did not answer."

/** Where it went wrong. Only a PC that never said a word counts as one that does not answer. */
internal fun IOException.toFailure(answered: Boolean): StreamFailure = when {
    this is StreamRouteException -> failure
    this is NvHttpException || this is SSLException || answered -> StreamFailure.REFUSED
    else -> StreamFailure.NO_ANSWER
}
