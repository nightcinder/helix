package com.onyxlens.helix.selkies

import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Timeouts for the Selkies desktop path, above Plugin-Selkies 0.1.0 deadlines. */
internal object SelkiesTimeouts {
    /** A managed container may take 60 s to start plus up to 10 s of probing. */
    const val LAUNCH_MS = 90_000L
    /** Outlast the plugin's 10 s probe and 30 s forward/socket timeouts. */
    const val CLOSE_MS = 45_000L
    const val PROXY_IO_MS = 45_000L
    /** Above the plugin's 30 s WebSocket handshake limit, below the proxy read timeout. */
    const val WEBSOCKET_OPEN_MS = 40_000L

    /** Derived proxy client; callTimeout stays off so an upgraded WebSocket is not cut by a total limit. */
    fun proxyClient(base: OkHttpClient): OkHttpClient =
        base.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(PROXY_IO_MS, TimeUnit.MILLISECONDS)
            .readTimeout(PROXY_IO_MS, TimeUnit.MILLISECONDS)
            .writeTimeout(PROXY_IO_MS, TimeUnit.MILLISECONDS)
            .build()
}
