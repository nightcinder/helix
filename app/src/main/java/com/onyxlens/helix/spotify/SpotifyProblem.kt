package com.onyxlens.helix.spotify

import java.util.concurrent.TimeUnit

private const val NO_ANSWER = "Spotify did not answer. Check the connection."

/** The line on screen for a call that failed. [playerCommand]: only that needs Premium and an active player. */
internal fun spotifyProblem(error: Throwable, playerCommand: Boolean): String = when (error) {
    is SpotifyApiException.NotFound ->
        if (playerCommand) SpotifyViewModel.NO_ACTIVE_LOCAL_PLAYER else "Spotify does not have this any more."
    is SpotifyApiException.Forbidden ->
        "Spotify refused this." + if (playerCommand) " Playing from Helix needs Spotify Premium." else ""
    is SpotifyApiException.Unauthorized ->
        "Spotify did not accept the sign-in. Try again."
    // A sign-in that has ended signs out by itself. Without a token but still signed in, the renewal got no answer.
    is SpotifyApiException.NotSignedIn, is SpotifyApiException.Network -> NO_ANSWER
    is SpotifyApiException.RateLimited -> spotifyWaitLine(error.retryAfterSeconds ?: 0)
    is SpotifyApiException.Http -> "Spotify has a problem (HTTP ${error.code}). Try again in a moment."
    is SpotifyApiException.Malformed -> "Spotify sent an answer that Helix cannot read."
    else -> error.message ?: "Spotify request failed"
}

/** Counts down on screen. */
internal fun spotifyWaitLine(seconds: Long): String =
    if (seconds > 0) {
        "Spotify wants a pause. Try again in ${formatSpotifyDuration(TimeUnit.SECONDS.toMillis(seconds))}."
    } else {
        "Spotify wanted a pause. You can try again now."
    }

/** The next call would fail in the same way, whatever it asks for. */
private fun holdsForEveryCall(error: Throwable): Boolean = when (error) {
    is SpotifyApiException.RateLimited,
    is SpotifyApiException.Unauthorized,
    is SpotifyApiException.NotSignedIn,
    is SpotifyApiException.Network,
    -> true
    else -> false
}

/** Asks one thing after the other, until Spotify refuses in a way that holds for the rest too. */
internal class SpotifyCallsInTurn {
    private var refusal: Throwable? = null

    suspend fun <T> ask(call: suspend () -> Result<T>): Result<T> {
        refusal?.let { return Result.failure(it) }
        return call().onFailure { if (holdsForEveryCall(it)) refusal = it }
    }
}
