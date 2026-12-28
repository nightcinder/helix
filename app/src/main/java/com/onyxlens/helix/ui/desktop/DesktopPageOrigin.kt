package com.onyxlens.helix.ui.desktop

import android.net.Uri

internal data class DesktopPageOrigin(val scheme: String, val host: String, val port: Int) {
    companion object {
        fun from(url: String): DesktopPageOrigin? {
            val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase()
            val host = uri.host?.lowercase()
            return if (scheme == "http" && host == "127.0.0.1" && uri.port > 0) {
                DesktopPageOrigin(scheme, host, uri.port)
            } else {
                null
            }
        }
    }
}

