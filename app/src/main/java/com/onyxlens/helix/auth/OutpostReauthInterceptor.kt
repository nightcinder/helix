package com.onyxlens.helix.auth

import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Renews expired Authentik proxy-outpost cookies without user interaction and retries the request once.
 *
 * Protected hosts sit behind Authentik forward auth. Their `authentik_proxy_*` cookies expire after a
 * few hours, while the `authentik_session` cookie lasts much longer. Once the outpost cookie is gone, the proxy
 * answers every request with a redirect to the outpost start page, which ends on an Authentik HTML page, so API
 * calls failed with a parse error until the user signed in again.
 *
 * Concurrent bounces for the same host wait on one lock and share a single refresh, with per-host reuse and
 * exponential backoff on failures so a broken provider never loops full sign-in across unrelated hosts.
 *
 * Only installed on the app's shared client. The auth manager builds its own client without it, so the refresh
 * requests never come back through here.
 */
class OutpostReauthInterceptor(
    /** Hosts behind Authentik forward auth (Termix, House). */
    private val protectedHosts: () -> Set<String>,
    /** Authentik's own host. */
    private val authentikHost: () -> String,
    /** Blocking outpost-cookie refresh; true when new cookies were issued. */
    private val refreshOutposts: () -> Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Optional per-host refresh override so one host's bounce does not re-auth unrelated hosts. */
    private val refreshForHost: ((String) -> Boolean)? = null,
) : Interceptor {

    private data class HostRefreshState(
        val lastAttemptAtMs: Long,
        val lastOk: Boolean,
        val consecutiveFailures: Int,
    )

    private val lock = Any()
    private val hostStates = mutableMapOf<String, HostRefreshState>()

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!isEligible(request.url)) return chain.proceed(request)

        val response = chain.proceed(request)
        if (!isOutpostBounce(request.url, response)) return response
        // A one-shot body (a stream) cannot be sent twice; let the caller see the failure.
        if (request.body?.isOneShot() == true) return response

        if (!refreshOnce(request.url.host)) return response
        response.close()
        return chain.proceed(request)
    }

    private fun isEligible(url: HttpUrl): Boolean =
        url.host in protectedHosts() && !url.encodedPath.startsWith(OUTPOST_PATH_PREFIX)

    /**
     * The proxy bounced the request to Authentik: a followed redirect that ended on the Authentik host or an
     * outpost path, or (for clients that do not follow redirects) a redirect pointing there.
     */
    internal fun isOutpostBounce(original: HttpUrl, response: Response): Boolean {
        val finalUrl = response.request.url
        if (finalUrl.host != original.host && isAuthUrl(finalUrl)) return true
        if (response.priorResponse != null && finalUrl.encodedPath.startsWith(OUTPOST_PATH_PREFIX)) return true
        if (response.code in 300..399) {
            val location = response.header("Location") ?: return false
            val target = original.resolve(location) ?: return false
            return isAuthUrl(target)
        }
        return false
    }

    private fun isAuthUrl(url: HttpUrl): Boolean =
        url.host == authentikHost() || url.encodedPath.startsWith(OUTPOST_PATH_PREFIX)

    /** Single-flight per host: concurrent bounces share one refresh, with backoff on repeated failures. */
    private fun refreshOnce(host: String): Boolean = synchronized(lock) {
        val now = clock()
        val prev = hostStates[host]
        val cooldown = if (prev != null && !prev.lastOk) {
            backoffFor(prev.consecutiveFailures)
        } else {
            REUSE_WINDOW_MS
        }
        if (prev != null && prev.lastAttemptAtMs != 0L && now - prev.lastAttemptAtMs < cooldown) {
            return prev.lastOk
        }
        val ok = runCatching { refreshForHost?.invoke(host) ?: refreshOutposts() }.getOrDefault(false)
        val failures = if (ok) 0 else (prev?.consecutiveFailures ?: 0) + 1
        hostStates[host] = HostRefreshState(lastAttemptAtMs = clock(), lastOk = ok, consecutiveFailures = failures)
        ok
    }

    private fun backoffFor(failures: Int): Long {
        val shift = (failures - 1).coerceIn(0, MAX_BACKOFF_SHIFT)
        return (REUSE_WINDOW_MS shl shift).coerceAtMost(MAX_FAILURE_BACKOFF_MS)
    }

    companion object {
        const val OUTPOST_PATH_PREFIX = "/outpost.goauthentik.io/"
        const val REUSE_WINDOW_MS = 30_000L
        const val MAX_FAILURE_BACKOFF_MS = 300_000L
        private const val MAX_BACKOFF_SHIFT = 4
    }
}
