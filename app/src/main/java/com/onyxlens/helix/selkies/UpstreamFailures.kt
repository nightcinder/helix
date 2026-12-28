package com.onyxlens.helix.selkies

import com.onyxlens.helix.api.termixNetworkError
import com.onyxlens.helix.core.model.DesktopFailure
import okhttp3.HttpUrl
import okhttp3.Response
import java.io.IOException

/** Failure classification shared by the HTTP and WebSocket sides of the Termix Selkies upstream. */
@Suppress("MagicNumber", "ReturnCount") // HTTP status codes and redirect checks are the protocol rules here.
internal object UpstreamFailures {
    fun isAuthRedirect(isAuthHost: (String) -> Boolean, requestUrl: HttpUrl, location: String?): Boolean {
        if (location.isNullOrBlank()) return false
        val target = requestUrl.resolve(location) ?: return false
        if (target.encodedPath.startsWith("/outpost.goauthentik.io/")) return true
        if (isAuthHost(target.host)) return true
        return target.host != requestUrl.host
    }

    fun networkFailure(error: IOException): DesktopFailure {
        val message = termixNetworkError(error).message
        return DesktopFailure(DesktopFailure.Kind.UNREACHABLE, message)
    }

    fun webSocketFailure(
        isAuthHost: (String) -> Boolean,
        requestUrl: HttpUrl,
        error: Throwable,
        response: Response?,
    ): DesktopFailure {
        val code = response?.code
        val location = response?.header("Location")
        return when {
            code == 401 || code == 403 ||
                (code != null && code in 300..399 && isAuthRedirect(isAuthHost, requestUrl, location)) ->
                DesktopFailure(DesktopFailure.Kind.SIGNED_OUT)
            code == 404 -> DesktopFailure(DesktopFailure.Kind.SESSION_ENDED, "This desktop session has ended.")
            code == 502 || code == 504 || code == 521 || code == 522 || code == 523 ->
                DesktopFailure(DesktopFailure.Kind.UNREACHABLE, "The desktop host did not answer.")
            error is IOException -> networkFailure(error)
            else -> DesktopFailure(DesktopFailure.Kind.CONNECTION_LOST, "The desktop connection failed.")
        }
    }
}
