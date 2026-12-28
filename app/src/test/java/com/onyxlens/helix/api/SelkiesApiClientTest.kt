package com.onyxlens.helix.api

import com.onyxlens.helix.core.model.TermixApiException
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class SelkiesApiClientTest {
    private lateinit var server: MockWebServer
    private lateinit var api: SelkiesApiClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val client = OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .build()
        api = SelkiesApiClient(client, server.url("/").toString())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun launch_postsHostIdAndReadsTheSessionToken() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody("""{"token":"abc_DEF-123","directUrl":null,"managed":false}"""),
        )
        val result = api.launch(12)
        val recorded = server.takeRequest()
        assertEquals("POST", recorded.method)
        assertEquals("/plugin-api/selkies/launch/12", recorded.path)
        assertEquals("true", recorded.getHeader("X-Electron-App"))
        assertEquals("application/json; charset=utf-8", recorded.getHeader("Content-Type"))
        assertEquals("{}", recorded.body.readUtf8())
        assertEquals("abc_DEF-123", result.token)
        assertEquals(null, result.directUrl)
        assertFalse(result.managed)
    }

    @Test
    fun launchPluginRefusal_keepsCodeAndWords() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(409).setBody(
                """{"error":"The Selkies server is not in WebSocket mode.","code":"websocket-mode-inactive"}""",
            ),
        )
        try {
            api.launch(3)
            throw AssertionError("expected HttpError")
        } catch (e: TermixApiException.HttpError) {
            assertEquals(409, e.httpStatus)
            assertEquals("websocket-mode-inactive", e.errorCode)
            assertEquals("The Selkies server is not in WebSocket mode.", e.message)
        }
    }

    @Test
    fun launch401DataExpired_isDataExpired() = runTest {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"DATA_EXPIRED"}"""))
        try {
            api.launch(3)
            throw AssertionError("expected DataExpired")
        } catch (e: TermixApiException.DataExpired) {
            assertEquals(401, e.httpStatus)
        }
    }

    @Test
    fun launch401Plain_isUnauthorized() = runTest {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"Unauthorized"}"""))
        try {
            api.launch(3)
            throw AssertionError("expected Unauthorized")
        } catch (e: TermixApiException.Unauthorized) {
            assertEquals(401, e.httpStatus)
        }
    }

    @Test
    fun launchRedirectedToSignInPage_isUnauthorized() = runTest {
        val authServer = MockWebServer()
        authServer.start()
        try {
            authServer.enqueue(MockResponse().setResponseCode(200).setBody("<html>sign in</html>"))
            server.enqueue(
                MockResponse().setResponseCode(302)
                    .setHeader("Location", authServer.url("/if/flow/passkey").toString()),
            )
            try {
                api.launch(3)
                throw AssertionError("expected Unauthorized")
            } catch (e: TermixApiException.Unauthorized) {
                assertEquals(401, e.httpStatus)
            }
        } finally {
            authServer.shutdown()
        }
    }

    @Test
    fun launchTokenWithPathCharacters_isParseError() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody("""{"token":"../bad","directUrl":null}"""),
        )
        try {
            api.launch(3)
            throw AssertionError("expected ParseError")
        } catch (e: TermixApiException.ParseError) {
            assertTrue(e.message.contains("without a session token"))
        }
    }

    @Test
    fun launchBlankToken_isParseError() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"token":"","directUrl":null}"""))
        try {
            api.launch(3)
            throw AssertionError("expected ParseError")
        } catch (e: TermixApiException.ParseError) {
            assertTrue(e.message.contains("without a session token"))
        }
    }

    @Test
    fun launchNetworkFailure_hasSafeWords() = runTest {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        try {
            api.launch(3)
            throw AssertionError("expected NetworkError")
        } catch (e: TermixApiException.NetworkError) {
            assertFalse(e.message.contains("127.0.0.1"))
            assertEquals("The connection to Termix failed", e.message)
        }
    }

    @Test
    fun close_postsTheTokenPathAndReadsClosed() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"closed":false}"""))
        val result = api.close("abc_DEF-123")
        val recorded = server.takeRequest()
        assertEquals("POST", recorded.method)
        assertEquals("/plugin-api/selkies/sessions/abc_DEF-123/close", recorded.path)
        assertEquals("true", recorded.getHeader("X-Electron-App"))
        assertFalse(result.closed)
    }
}
