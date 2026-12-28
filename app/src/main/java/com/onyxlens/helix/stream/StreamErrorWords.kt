package com.onyxlens.helix.stream

import com.onyxlens.helix.core.model.StreamFailure
import com.onyxlens.helix.stream.nv.NvHttpException
import com.onyxlens.helix.stream.nv.NvNotPairedException
import com.onyxlens.helix.stream.nv.NvPairingUnknownException
import java.io.IOException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException

/**
 * An error for the screen. The text of a network error holds the address and words for a programmer; it belongs in the
 * log. What the PC itself answered, and what Helix wrote about the way to it, is shown as it is. [answered] is true
 * when the PC has answered before in the same try.
 */
internal fun IOException.inWords(answered: Boolean = false): String = when (this) {
    is NvHttpException, is NvPairingUnknownException, is NvNotPairedException, is StreamRouteException -> message
    is SSLException -> "The PC did not accept the secure connection."
    else -> null
} ?: if (answered) "The PC stopped answering." else "The PC did not answer."

private const val FIRST_SERVER_ERROR = 500

/** The host failed at it, which can pass. Without a code of the host the client itself found out that it cannot be. */
private val NvHttpException.isServerTrouble: Boolean get() = statusCode >= FIRST_SERVER_ERROR

/** True for a certificate that is not the one from the pairing. Any other trouble with the connection can pass. */
private val SSLException.isAboutTheCertificate: Boolean
    get() = generateSequence<Throwable>(this) { it.cause }.any { it is CertificateException }

/**
 * Where it went wrong. Only a PC that never said a word counts as one that does not answer. One that did, and then
 * failed in a way that can pass, is not ready yet.
 */
internal fun IOException.toFailure(answered: Boolean): StreamFailure = when {
    this is StreamRouteException -> failure
    this is NvPairingUnknownException -> StreamFailure.PAIRING_UNKNOWN
    this is NvNotPairedException -> StreamFailure.NOT_PAIRED
    this is NvHttpException -> if (isServerTrouble) StreamFailure.NOT_READY else StreamFailure.REFUSED
    this is SSLException -> if (isAboutTheCertificate) StreamFailure.REFUSED else StreamFailure.NOT_READY
    answered -> StreamFailure.NOT_READY
    else -> StreamFailure.NO_ANSWER
}
