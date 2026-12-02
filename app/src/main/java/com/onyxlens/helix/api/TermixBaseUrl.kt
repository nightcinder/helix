package com.onyxlens.helix.api

import com.onyxlens.helix.core.model.TermixApiException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * The trimmed Termix base URL when it is an absolute http(s) URL, or null when it is blank or relative.
 * That is the fresh-install state: HELIX_TERMIX_URL is not set and no URL was entered on the sign-in screen.
 *
 * OkHttp rejects a relative URL with "Expected URL scheme 'http' or 'https' but no scheme was found for
 * /host/...", so every Termix client checks here before it builds a request.
 */
internal fun absoluteTermixBaseUrlOrNull(raw: String): String? {
    val trimmed = raw.trim().trimEnd('/')
    if (trimmed.isEmpty()) return null
    val url = trimmed.toHttpUrlOrNull() ?: return null
    // HttpUrl only parses http/https; kept explicit so the contract is visible at the call site.
    return trimmed.takeIf { url.scheme == "http" || url.scheme == "https" }
}

/** [absoluteTermixBaseUrlOrNull], as a typed failure instead of an OkHttp IllegalArgumentException. */
internal fun requireTermixBaseUrl(raw: String): String =
    absoluteTermixBaseUrlOrNull(raw) ?: throw TermixApiException.NotConfigured()
