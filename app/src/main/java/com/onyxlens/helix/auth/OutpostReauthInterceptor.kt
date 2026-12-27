package com.onyxlens.helix.auth

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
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
 * Concurrent bounces for the same host wait on that host's lock and share a single refresh, with per-host reuse and
 * exponential backoff on failures so a broken provider never blocks or loops full sign-in across unrelated hosts.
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

    private class HostSlot {
        val lock = Any()
        val resetGen = AtomicLong(0L)
        var lastAttemptAtMs = 0L
        var lastOk = false
        var consecutiveFailures = 0
        var appliedGlobalGen = 0L
        var appliedSlotGen = 0L
    }

    private val globalResetGen = AtomicLong(0L)
    private val hostSlots = ConcurrentHashMap<String, HostSlot>()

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

    /** Clears failure backoff (for all hosts when [host] is null, or just one host). */
    fun clearBackoff(host: String? = null) {
        if (host == null) {
            globalResetGen.incrementAndGet()
        } else {
            hostSlots[normalizeHost(host)]?.resetGen?.incrementAndGet()
        }
    }

    private fun isEligible(url: HttpUrl): Boolean {
        val host = normalizeHost(url.host)
        val allowed = protectedHosts().any { normalizeHost(it) == host }
        return allowed && !url.encodedPath.startsWith(OUTPOST_PATH_PREFIX)
    }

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
            val target = finalUrl.resolve(location) ?: return false
            return isAuthUrl(target)
        }
        return false
    }

    private fun isAuthUrl(url: HttpUrl): Boolean {
        val authHost = normalizeHost(authentikHost())
        return (authHost.isNotEmpty() && normalizeHost(url.host) == authHost) ||
            url.encodedPath.startsWith(OUTPOST_PATH_PREFIX)
    }

    /** Single-flight per host: concurrent bounces for one host share a refresh without blocking other hosts. */
    private fun refreshOnce(rawHost: String): Boolean {
        val host = normalizeHost(rawHost)
        val slot = hostSlots.computeIfAbsent(host) { HostSlot() }
        synchronized(slot.lock) {
            val now = clock()
            val startGlobal = globalResetGen.get()
            val startSlot = slot.resetGen.get()
            val cooldown = if (!slot.lastOk && slot.consecutiveFailures > 0) {
                backoffFor(slot.consecutiveFailures)
            } else {
                REUSE_WINDOW_MS
            }
            val notReset = slot.appliedGlobalGen == startGlobal && slot.appliedSlotGen == startSlot
            if (!notReset) {
                slot.lastAttemptAtMs = 0L
                slot.lastOk = false
                slot.consecutiveFailures = 0
            } else if (slot.lastAttemptAtMs != 0L && (now - slot.lastAttemptAtMs) in 0 until cooldown) {
                return slot.lastOk
            }
            val ok = runCatching { refreshForHost?.invoke(host) ?: refreshOutposts() }.getOrDefault(false)
            val resetDuringCall = globalResetGen.get() != startGlobal || slot.resetGen.get() != startSlot
            if (!resetDuringCall) {
                slot.lastAttemptAtMs = clock()
                slot.lastOk = ok
                slot.consecutiveFailures = if (ok) 0 else slot.consecutiveFailures + 1
            } else {
                slot.lastAttemptAtMs = 0L
                slot.lastOk = false
                slot.consecutiveFailures = 0
            }
            slot.appliedGlobalGen = startGlobal
            slot.appliedSlotGen = startSlot
            return ok
        }
    }

    private fun backoffFor(failures: Int): Long {
        val shift = (failures - 1).coerceIn(0, MAX_BACKOFF_SHIFT)
        return (REUSE_WINDOW_MS shl shift).coerceAtMost(MAX_FAILURE_BACKOFF_MS)
    }

    private fun normalizeHost(raw: String): String = raw.trim().lowercase(Locale.US)

    companion object {
        const val OUTPOST_PATH_PREFIX = "/outpost.goauthentik.io/"
        const val REUSE_WINDOW_MS = 30_000L
        const val MAX_FAILURE_BACKOFF_MS = 300_000L
        private const val MAX_BACKOFF_SHIFT = 4
    }
}
