package com.onyxlens.helix.selkies

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelkiesProxyRoutesTest {
    private val token = "a".repeat(43)

    @Test
    fun httpRoutes_allowOnlyThisSessionTree() {
        assertTrue(SelkiesProxyRoutes.isAllowedHttpPath(token, "/plugin-api/selkies/s/$token/"))
        assertTrue(SelkiesProxyRoutes.isAllowedHttpPath(token, "/plugin-api/selkies/s/$token/js/app.js"))
        assertTrue(SelkiesProxyRoutes.isAllowedHttpPath(token, "/plugin-api/selkies/s/$token"))
        assertFalse(SelkiesProxyRoutes.isAllowedHttpPath(token, "/plugin-api/docker/containers/x"))
        assertFalse(SelkiesProxyRoutes.isAllowedHttpPath(token, "/plugin-api/selkies/s/other/"))
        assertFalse(SelkiesProxyRoutes.isAllowedHttpPath(token, "/plugin-api/selkies/s/$token/../other"))
        assertFalse(SelkiesProxyRoutes.isAllowedHttpPath(token, "/plugin-api/selkies/s/$token/%2e%2e/x"))
        assertFalse(SelkiesProxyRoutes.isAllowedHttpPath(token, "/plugin-api/selkies/s/$token/%2fetc"))
    }

    @Test
    fun websocketTarget_requiresThisTokenAndAPluginSocketPath() {
        assertTrue(
            SelkiesProxyRoutes.isAllowedWebSocketTarget(
                token,
                "/plugin-ws/selkies/stream?t=$token&p=websockets&role=viewer",
            ),
        )
        assertTrue(
            SelkiesProxyRoutes.isAllowedWebSocketTarget(
                token,
                "/plugin-ws/selkies/stream?t=$token&p=webrtc/signaling",
            ),
        )
        assertFalse(SelkiesProxyRoutes.isAllowedWebSocketTarget(token, "/plugin-ws/selkies/stream?p=websockets"))
        assertFalse(
            SelkiesProxyRoutes.isAllowedWebSocketTarget(token, "/plugin-ws/selkies/stream?t=other&p=websockets"),
        )
        assertFalse(SelkiesProxyRoutes.isAllowedWebSocketTarget(token, "/plugin-ws/selkies/stream?t=$token&p=tokens"))
        assertFalse(SelkiesProxyRoutes.isAllowedWebSocketTarget(token, "/plugin-ws/ssh-terminal/terminal?t=$token"))
    }

    @Test
    fun malformedPercentEscapes_areRefusedWithoutThrowing() {
        assertFalse(SelkiesProxyRoutes.isAllowedWebSocketTarget(token, "/plugin-ws/selkies/stream?t=%"))
        assertFalse(
            SelkiesProxyRoutes.isAllowedWebSocketTarget(token, "/plugin-ws/selkies/stream?t=$token&p=%"),
        )
        assertFalse(
            SelkiesProxyRoutes.isAllowedWebSocketTarget(token, "/plugin-ws/selkies/stream?t=$token&p=websockets&x=%ZZ"),
        )
    }

    @Test
    fun unsafeTargets_areRejected() {
        assertFalse(SelkiesProxyRoutes.isSafeTarget("/plugin-ws/selkies/stream\r\nInjected: x"))
        assertFalse(SelkiesProxyRoutes.isSafeTarget("//evil.example/plugin-ws/selkies/stream"))
        assertFalse(SelkiesProxyRoutes.isSafeTarget("/plugin-ws/selkies/stream?t=a b"))
    }
}
