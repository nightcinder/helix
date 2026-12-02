package com.onyxlens.helix.ui.state

import android.util.Log
import com.onyxlens.helix.core.model.TermixApiException

private const val ERROR_LOG_TAG = "HelixErrors"

/**
 * Copy for the on-screen error banner. Only these cases are rewritten, into something the owner can act on:
 * a Termix base URL that is not set yet, and a reply Helix could not parse. Every other error keeps its own
 * message, so nothing is hidden. The throwable always goes to the log first, so the technical detail survives.
 */
internal fun userFacingErrorMessage(error: Throwable?): String? {
    if (error == null) return null
    Log.w(ERROR_LOG_TAG, "Request failed", error)
    return when (error) {
        is TermixApiException.NotConfigured ->
            "Connect to Termix in Settings to load hosts and files"
        is TermixApiException.ParseError ->
            "Termix sent a reply Helix could not read. Check the Termix URL in Settings"
        else -> error.message
    }
}
