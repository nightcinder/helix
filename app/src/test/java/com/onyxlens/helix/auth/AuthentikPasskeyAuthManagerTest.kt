package com.onyxlens.helix.auth

import androidx.lifecycle.ViewModelStore
import com.onyxlens.helix.core.api.HomelabRepository
import com.onyxlens.helix.core.auth.PasskeyAssertionRequester
import com.onyxlens.helix.core.model.AuthPhase
import com.onyxlens.helix.core.model.AuthentikConfig
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.ui.FakeDisplayProbe
import com.onyxlens.helix.ui.FakeHomelabRepository
import com.onyxlens.helix.ui.state.DashboardViewModel
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AuthentikPasskeyAuthManagerTest {
    private val authentik = MockWebServer()
    private val termix = MockWebServer()

    private val authLog = mutableListOf<String>()
    private val termixLog = mutableListOf<String>()
    @Volatile private var dataStatusBody = """{"unlocked":true}"""
    @Volatile private var dataStatusCode = 200
    @Volatile private var failTermixWithDisconnect = false
    @Volatile private var outpostGate: CountDownLatch? = null
    @Volatile private var outpostEntered: CountDownLatch? = null
    private var requestedChallenge: String? = null
    private lateinit var lastHttpClient: OkHttpClient

    private val jwt = "header.eyJ1c2VybmFtZSI6InVzZXIifQ.sig"

    private fun cfg(
        prometheusBaseUrl: String = "",
        grafanaBaseUrl: String = "",
        houseBaseUrl: String = "",
    ) = AuthentikConfig(
        authentikBaseUrl = "http://authentik.example.com:${authentik.port}",
        termixBaseUrl = "http://termix.example.com:${termix.port}",
        prometheusBaseUrl = prometheusBaseUrl,
        grafanaBaseUrl = grafanaBaseUrl,
        houseBaseUrl = houseBaseUrl,
    )

    @Before
    fun setUp() {
        authentik.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                authLog += "${request.method} ${request.path}"
                return when {
                    request.method == "GET" && request.path!!.startsWith("/api/v3/flows/executor/passkey-only-authentication/") ->
                        MockResponse().setBody(
                            """{"component":"ak-stage-authenticator-validate","device_challenges":[
                               {"device_class":"webauthn","challenge":{"challenge":"abc","rpId":"example.com"}}]}""",
                        )
                    request.method == "POST" ->
                        MockResponse()
                            .addHeader("Set-Cookie", "authentik_session=sess; Path=/; HttpOnly; Max-Age=86400")
                            .setBody("""{"component":"xak-flow-redirect","to":"/"}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        termix.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val entry = "${request.method} ${request.path} auth=${request.getHeader("Authorization")}"
                synchronized(termixLog) { termixLog += entry }
                val p = request.path!!
                return when {
                    failTermixWithDisconnect && !p.startsWith("/users/data-status") -> {
                        if (p.startsWith("/outpost.goauthentik.io/start")) {
                            outpostEntered?.countDown()
                            outpostGate?.await(5, TimeUnit.SECONDS)
                        }
                        MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START)
                    }
                    p.startsWith("/outpost.goauthentik.io/start") ->
                        MockResponse().setResponseCode(302)
                            .addHeader("Set-Cookie", "authentik_proxy_t1=tp; Path=/; Max-Age=14400")
                            .addHeader("Location", "/")
                    p.startsWith("/users/auth/oidc/start") ->
                        if (request.getHeader("Cookie")?.contains("authentik_proxy_t1=tp") == true)
                            MockResponse().setResponseCode(302)
                                .addHeader("Location", "termix-mobile://oidc-callback?token=$jwt")
                        else MockResponse().setResponseCode(403)
                    p.startsWith("/users/data-status") ->
                        MockResponse().setResponseCode(dataStatusCode).setBody(dataStatusBody)
                    else -> MockResponse().setBody("ok")
                }
            }
        }
        listOf(authentik, termix).forEach { it.start() }
    }

    @After
    fun tearDown() {
        listOf(authentik, termix).forEach { it.shutdown() }
    }

    /** The write fails, as with a full disk. */
    @Test
    fun addressesThatCouldNotBeStored_areNotTaken() = runTest {
        val memory = InMemoryCryptoStore()
        var full = false
        val store = object : CryptoStore by memory {
            override suspend fun putString(key: String, value: String) {
                if (full) throw IOException("disk full")
                memory.putString(key, value)
            }
        }
        val (manager, _, session) = newManager(store)
        manager.updateConfig(cfg())
        full = true
        val other = cfg().copy(grafanaBaseUrl = "https://new.example.com")
        assertTrue(runCatching { manager.updateConfig(other) }.isFailure)
        manager.refreshOutpostCookies(force = true)
        assertEquals(cfg(), manager.sessionState.value.config)
        assertEquals(cfg(), session.config())
    }

    private fun newManager(
        store: CryptoStore = InMemoryCryptoStore(),
        clock: () -> Long = System::currentTimeMillis,
        onDataExpired: (AuthentikPasskeyAuthManager) -> Unit = {},
    ): Triple<AuthentikPasskeyAuthManager, EncryptedCookieJar, TermixSessionStore> {
        val jar = EncryptedCookieJar(store)
        val session = TermixSessionStore(store)
        val loopback = InetAddress.getByName("127.0.0.1")
        // The fake servers speak plain HTTP on this machine, under example.com names.
        val fakeServers = { host: String -> host.endsWith("example.com") }
        val interceptor = TermixAuthInterceptor(session, allowCleartext = fakeServers)
        val http = OkHttpClient.Builder()
            .cookieJar(jar)
            .dns(object : Dns {
                override fun lookup(hostname: String) =
                    if (hostname.endsWith("example.com")) listOf(loopback) else Dns.SYSTEM.lookup(hostname)
            })
            .addInterceptor(interceptor)
            .build()
        val requester = PasskeyAssertionRequester { req ->
            requestedChallenge = req
            Result.success("""{"id":"cred","rawId":"cred","type":"public-key","response":{"signature":"sig"}}""")
        }
        val manager = AuthentikPasskeyAuthManager(
            http, jar, session, requester, clock,
            termixInterceptor = TermixAuthInterceptor(session, allowCleartext = fakeServers),
        )
        interceptor.listener = DataExpiredListener { onDataExpired(manager) }
        lastHttpClient = http
        return Triple(manager, jar, session)
    }

    @Test
    fun fullPasskeyToTermixFlow() = runTest {
        val (manager, jar, session) = newManager()
        manager.updateConfig(cfg())

        val result = manager.signInWithPasskey()
        assertTrue(result.exceptionOrNull()?.toString(), result.isSuccess)

        // Authentik flow executor + WebAuthn challenge handed to requester
        // The flow page is loaded first for the authentik_csrf cookie, then the executor.
        assertTrue(authLog.first().startsWith("GET /if/flow/passkey-only-authentication/"))
        assertTrue(authLog.any { it.startsWith("GET /api/v3/flows/executor/passkey-only-authentication/") })
        assertTrue(authLog.any { it.startsWith("POST /api/v3/flows/executor/passkey-only-authentication/") })
        assertTrue(requestedChallenge!!.contains("\"challenge\":\"abc\""))
        assertNotNull(jar.findCookie("authentik.example.com", "authentik_session"))

        // separate proxy cookies per host
        assertEquals("tp", jar.findCookie("termix.example.com", "authentik_proxy_")?.value)

        // OIDC + JWT + data-status with Bearer
        assertTrue(termixLog.any { it.startsWith("GET /users/auth/oidc/start?returnTo=termix-mobile") })
        assertEquals(jwt, session.jwt())
        assertTrue(termixLog.any { it == "GET /users/data-status auth=Bearer $jwt" })

        val state = manager.sessionState.value
        assertEquals(AuthPhase.AUTHENTICATED, state.phase)
        assertTrue(state.isDekUnlocked)
        assertEquals("user", state.username)
        assertEquals(jwt, manager.getTermixJwt())
    }

    @Test
    fun signInAndRefreshWithBlankMoonlightUrl() = runTest {
        val store = InMemoryCryptoStore()
        val (manager, _, session) = newManager(store)
        val config = cfg()
        store.putString(
            "auth_config_v1",
            """{"authentikBaseUrl":"${config.authentikBaseUrl}","termixBaseUrl":"${config.termixBaseUrl}",
                "moonlightBaseUrl":""}""",
        )
        manager.initialize()
        assertEquals(config.termixBaseUrl, session.config().termixBaseUrl)

        val signedIn = manager.signInWithPasskey()
        assertTrue(signedIn.exceptionOrNull()?.toString(), signedIn.isSuccess)
        assertEquals(jwt, session.jwt())

        val refresh = manager.refreshOutpostCookies(force = true)
        assertTrue(refresh.exceptionOrNull()?.toString(), refresh.isSuccess)
        assertEquals(2, termixLog.count { it.startsWith("GET /outpost.goauthentik.io/start") })
    }

    @Test
    fun outpostRefreshIsSkippedWhileFreshUnlessForced() = runTest {
        val (manager, _, _) = newManager()
        manager.updateConfig(cfg())
        manager.signInWithPasskey()
        val before = termixLog.count { it.startsWith("GET /outpost.goauthentik.io/start") }
        assertTrue(manager.refreshOutpostCookies(force = false).isSuccess)
        assertEquals(before, termixLog.count { it.startsWith("GET /outpost.goauthentik.io/start") })
        assertTrue(manager.refreshOutpostCookies(force = true).isSuccess)
        assertEquals(before + 1, termixLog.count { it.startsWith("GET /outpost.goauthentik.io/start") })
    }

    @Test
    fun dataExpiredSilentlyReauthenticates() = runTest {
        val (manager, _, _) = newManager()
        manager.updateConfig(cfg())
        manager.signInWithPasskey()
        dataStatusCode = 401
        dataStatusBody = """{"code":"DATA_EXPIRED"}"""
        assertTrue(manager.checkDataStatus().isFailure)
        dataStatusCode = 200
        dataStatusBody = """{"unlocked":true}"""
        val r = manager.handleDataExpired()
        assertTrue(r.exceptionOrNull()?.toString(), r.isSuccess)
        assertTrue(manager.sessionState.value.isDekUnlocked)
        assertEquals(1, authLog.count { it.startsWith("POST") }) // no second passkey prompt
    }

    @Test
    fun dataExpiredStaysFlaggedWhenStillExpired() = runTest {
        val (manager, _, _) = newManager()
        manager.updateConfig(cfg())
        dataStatusCode = 401
        dataStatusBody = """{"code":"DATA_EXPIRED"}"""
        manager.signInWithPasskey()
        assertEquals(AuthPhase.DEK_EXPIRED, manager.sessionState.value.phase)
        assertFalse(manager.sessionState.value.isDekUnlocked)
    }

    /**
     * The app's own wiring: a dashboard request answers DATA_EXPIRED, the interceptor starts a recovery, and each
     * session state change of the failed recovery reloads the dashboard, which answers DATA_EXPIRED again.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun failedRecoveryDoesNotLoopThroughTheDashboard() {
        val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        val recoveries = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val store = ViewModelStore()
        Dispatchers.setMain(main)
        try {
            val (manager, _, _) = newManager(onDataExpired = { recoveries.launch { it.handleDataExpired() } })
            runBlocking {
                manager.updateConfig(cfg())
                assertTrue(manager.signInWithPasskey().isSuccess)
            }
            dataStatusCode = 401
            dataStatusBody = """{"code":"DATA_EXPIRED"}"""
            val before = oidcStarts()
            val dashboardUrl = "${cfg().termixBaseUrl}/users/data-status"
            val repository = object : HomelabRepository by FakeHomelabRepository() {
                override suspend fun refreshDashboard(): Result<Unit> = withContext(Dispatchers.IO) {
                    runCatching {
                        lastHttpClient.newCall(Request.Builder().url(dashboardUrl).build()).execute().close()
                    }
                }
            }
            val viewModel = DashboardViewModel(manager, repository, DisplayBackendDetector(FakeDisplayProbe()))
            store.put("dashboard", viewModel)

            Thread.sleep(2_000)

            assertEquals(1, oidcStarts() - before)
        } finally {
            store.clear()
            recoveries.cancel()
            Dispatchers.resetMain()
            main.close()
        }
    }

    @Test
    fun failedRecoveryIsRetriedAfterAMinuteOrAFreshSignIn() = runTest {
        var now = 1_000_000L
        val (manager, _, _) = newManager(clock = { now })
        manager.updateConfig(cfg())
        manager.signInWithPasskey()
        fun expire() {
            dataStatusCode = 401
            dataStatusBody = """{"code":"DATA_EXPIRED"}"""
        }
        expire()
        val before = oidcStarts()
        assertTrue(manager.handleDataExpired().isFailure)
        val failedState = manager.sessionState.value
        now += 59_999
        assertTrue(manager.handleDataExpired().isFailure)
        assertEquals(1, oidcStarts() - before)
        assertEquals(failedState, manager.sessionState.value)

        now += 1
        assertTrue(manager.handleDataExpired().isFailure)
        assertEquals(2, oidcStarts() - before)

        // A sign-in that unlocks the DEK ends the wait.
        dataStatusCode = 200
        dataStatusBody = """{"unlocked":true}"""
        assertTrue(manager.signInWithPasskey().isSuccess)
        expire()
        val afterSignIn = oidcStarts()
        assertTrue(manager.handleDataExpired().isFailure)
        assertEquals(1, oidcStarts() - afterSignIn)
    }

    @Test
    fun terminalReauthBypassesFailureCooldownAndClearsItOnSuccess() = runTest {
        var now = 1_000_000L
        val (manager, _, _) = newManager(clock = { now })
        manager.updateConfig(cfg())
        manager.signInWithPasskey()
        dataStatusCode = 401
        dataStatusBody = """{"code":"DATA_EXPIRED"}"""

        assertTrue(manager.handleDataExpired().isFailure)
        val afterFail = oidcStarts()

        // User taps "Sign in again" in the terminal (or unlock retries after a network switch).
        dataStatusCode = 200
        dataStatusBody = """{"unlocked":true}"""
        assertTrue(manager.onDataExpired().isSuccess)
        assertEquals(1, oidcStarts() - afterFail)
        assertTrue(manager.sessionState.value.isDekUnlocked)

        // A second locked terminal shares that sign-in.
        assertTrue(manager.onDataExpired().isSuccess)
        assertEquals(1, oidcStarts() - afterFail)
    }

    @Test
    fun byHandRecoveryBypassesFailedBackgroundCacheAndSharesInFlight() = runTest {
        var now = 1_000_000L
        val (manager, _, _) = newManager(clock = { now })
        manager.updateConfig(cfg())
        manager.signInWithPasskey()
        dataStatusCode = 401
        dataStatusBody = """{"code":"DATA_EXPIRED"}"""

        assertTrue(manager.handleDataExpired().isFailure)
        val afterFail = oidcStarts()
        now += 1_000

        // Person taps "Sign in again" within 60 s of a failed background recovery.
        dataStatusCode = 200
        dataStatusBody = """{"unlocked":true}"""
        assertTrue(manager.handleDataExpiredByHand().isSuccess)
        assertEquals(1, oidcStarts() - afterFail)
        assertTrue(manager.sessionState.value.isDekUnlocked)
        now += 6_000

        // Another tap during a running recovery shares that attempt, not a second one.
        val entered = CountDownLatch(1)
        val gate = CountDownLatch(1)
        outpostEntered = entered
        outpostGate = gate
        try {
            failTermixWithDisconnect = true
            dataStatusCode = 401
            dataStatusBody = """{"code":"DATA_EXPIRED"}"""
            val before = outpostStarts()
            val first = async(Dispatchers.IO) { manager.handleDataExpiredByHand() }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val second = async(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                manager.handleDataExpiredByHand()
            }
            val background = async(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                manager.handleDataExpired()
            }
            gate.countDown()
            assertTrue(first.await().isFailure)
            assertTrue(second.await().isFailure)
            assertTrue(background.await().isFailure)
            assertEquals(1, outpostStarts() - before)
        } finally {
            failTermixWithDisconnect = false
            dataStatusCode = 200
            dataStatusBody = """{"unlocked":true}"""
            gate.countDown()
            outpostEntered = null
            outpostGate = null
        }
    }

    @Test
    fun networkFailureWaitsUntilClearedByNetworkChange() = runTest {
        var now = 1_000_000L
        val (manager, _, _) = newManager(clock = { now })
        manager.updateConfig(cfg())
        manager.signInWithPasskey()

        failTermixWithDisconnect = true
        dataStatusCode = 401
        dataStatusBody = """{"code":"DATA_EXPIRED"}"""
        val before = outpostStarts()
        assertTrue(manager.handleDataExpired().isFailure)
        assertEquals(1, outpostStarts() - before)

        // While offline, dashboard reloads do not loop.
        now += 1_000
        assertTrue(manager.handleDataExpired().isFailure)
        assertEquals(1, outpostStarts() - before)

        // Once the network returns, backoff clears and the next attempt recovers at once.
        failTermixWithDisconnect = false
        dataStatusCode = 200
        dataStatusBody = """{"unlocked":true}"""
        manager.clearRecoveryBackoff()
        assertTrue(manager.handleDataExpired().isSuccess)
        assertEquals(2, outpostStarts() - before)
        assertTrue(manager.sessionState.value.isDekUnlocked)
    }

    @Test
    fun clearBackoffDuringInFlightFailureDoesNotCacheStaleCooldown() = runTest {
        var now = 1_000_000L
        val (manager, _, _) = newManager(clock = { now })
        manager.updateConfig(cfg())
        manager.signInWithPasskey()

        val entered = CountDownLatch(1)
        val gate = CountDownLatch(1)
        outpostEntered = entered
        outpostGate = gate
        try {
            failTermixWithDisconnect = true
            dataStatusCode = 401
            dataStatusBody = """{"code":"DATA_EXPIRED"}"""
            val before = outpostStarts()
            val inFlight = async(Dispatchers.IO) { manager.handleDataExpired() }
            assertTrue(entered.await(5, TimeUnit.SECONDS))

            // Network returns while the old dead-network attempt is still running.
            manager.clearRecoveryBackoff()
            gate.countDown()
            assertTrue(inFlight.await().isFailure)

            // The stale failure must not block the next recovery attempt.
            failTermixWithDisconnect = false
            dataStatusCode = 200
            dataStatusBody = """{"unlocked":true}"""
            now += 1_000
            assertTrue(manager.handleDataExpired().isSuccess)
            assertEquals(2, outpostStarts() - before)
        } finally {
            gate.countDown()
            outpostEntered = null
            outpostGate = null
        }
    }

    @Test
    fun signOutDuringInFlightRecoveryDoesNotCacheFailure() = runTest {
        var now = 1_000_000L
        val (manager, _, _) = newManager(clock = { now })
        manager.updateConfig(cfg())
        manager.signInWithPasskey()

        val entered = CountDownLatch(1)
        val gate = CountDownLatch(1)
        outpostEntered = entered
        outpostGate = gate
        try {
            failTermixWithDisconnect = true
            dataStatusCode = 401
            dataStatusBody = """{"code":"DATA_EXPIRED"}"""
            val inFlight = async(Dispatchers.IO) { manager.handleDataExpired() }
            assertTrue(entered.await(5, TimeUnit.SECONDS))

            val signOutJob = async(Dispatchers.IO) { manager.signOut() }
            gate.countDown()
            signOutJob.await()
            // Who waits for the old attempt gets its answer, not a cancellation.
            assertTrue(inFlight.await().isFailure)

            // A subsequent recovery attempt must not see a failure cached from before sign-out.
            failTermixWithDisconnect = false
            dataStatusCode = 200
            dataStatusBody = """{"unlocked":true}"""
            now += 1_000
            val afterSignOut = manager.handleDataExpired()
            assertTrue(afterSignOut.isFailure)
            assertTrue(
                afterSignOut.exceptionOrNull()?.message?.contains("No valid authentik_session") == true,
            )
        } finally {
            gate.countDown()
            outpostEntered = null
            outpostGate = null
        }
    }

    private fun oidcStarts(): Int =
        synchronized(termixLog) { termixLog.count { it.startsWith("GET /users/auth/oidc/start") } }

    private fun outpostStarts(): Int =
        synchronized(termixLog) { termixLog.count { it.startsWith("GET /outpost.goauthentik.io/start") } }

    @Test
    fun onOidcCallbackUriStoresJwt() = runTest {
        val (manager, _, session) = newManager()
        manager.updateConfig(cfg())
        val state = manager.newPendingState()
        val r = manager.onOidcCallbackUri("termix-mobile://oidc-callback?token=$jwt&helix_state=$state")
        assertTrue(r.isSuccess)
        assertEquals(jwt, session.jwt())
        // nonce is one-shot
        assertTrue(manager.onOidcCallbackUri("termix-mobile://oidc-callback?token=$jwt&helix_state=$state").isFailure)
        val state2 = manager.newPendingState()
        assertTrue(manager.onOidcCallbackUri("termix-mobile://oidc-callback?error=denied&helix_state=$state2").isFailure)
    }

    @Test
    fun unsolicitedOidcCallbackIsRejected() = runTest {
        val (manager, _, session) = newManager()
        manager.updateConfig(cfg())
        // no pending nonce
        assertTrue(manager.onOidcCallbackUri("termix-mobile://oidc-callback?token=$jwt").isFailure)
        // pending nonce but wrong / missing state
        manager.newPendingState()
        assertTrue(manager.onOidcCallbackUri("termix-mobile://oidc-callback?token=$jwt&helix_state=wrong").isFailure)
        manager.newPendingState()
        assertTrue(manager.onOidcCallbackUri("termix-mobile://oidc-callback?token=$jwt").isFailure)
        assertEquals(null, session.jwt())
    }

    @Test
    fun parallelDataExpiredCallsShareOneRecovery() = runTest {
        val (manager, _, _) = newManager()
        manager.updateConfig(cfg())
        manager.signInWithPasskey()
        val before = termixLog.count { it.startsWith("GET /users/auth/oidc/start") }
        val results = List(5) { async { manager.handleDataExpired() } }.map { it.await() }
        assertTrue(results.all { it.isSuccess })
        assertEquals(1, termixLog.count { it.startsWith("GET /users/auth/oidc/start") } - before)
        // within 5 s of success: cached, no rerun
        assertTrue(manager.handleDataExpired().isSuccess)
        assertEquals(1, termixLog.count { it.startsWith("GET /users/auth/oidc/start") } - before)
    }

    @Test
    fun bestEffortMonitoringAuthAcquiresCookiesAndToleratesOffLan403() = runTest {
        val prom = MockWebServer()
        val grafana = MockWebServer()
        var monitoringAllowed = true
        prom.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (!monitoringAllowed) return MockResponse().setResponseCode(403)
                return MockResponse().setResponseCode(302)
                    .addHeader("Set-Cookie", "authentik_proxy_p1=pp; Path=/; Max-Age=14400")
                    .addHeader("Location", "/")
            }
        }
        grafana.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (!monitoringAllowed) return MockResponse().setResponseCode(403)
                return if (request.path?.startsWith("/login/generic_oauth") == true) {
                    MockResponse().setResponseCode(302)
                        .addHeader("Set-Cookie", "grafana_session=gsess; Path=/; HttpOnly")
                        .addHeader("Location", "/")
                } else {
                    MockResponse().setBody("ok")
                }
            }
        }
        prom.start()
        grafana.start()
        try {
            val (manager, jar, _) = newManager()
            val monCfg = cfg(
                prometheusBaseUrl = "http://prometheus.example.com:${prom.port}",
                grafanaBaseUrl = "http://grafana.example.com:${grafana.port}",
            )
            assertTrue(manager.signInWithPasskey(monCfg).isSuccess)
            assertNotNull(jar.findCookie("prometheus.example.com", "authentik_proxy_"))
            assertNotNull(jar.findCookie("grafana.example.com", "grafana_session"))

            // Off-LAN 403 must not fail sign-in or outpost refresh
            monitoringAllowed = false
            jar.clear()
            assertTrue(manager.signInWithPasskey(monCfg).isSuccess)
            assertEquals(AuthPhase.AUTHENTICATED, manager.sessionState.value.phase)
        } finally {
            prom.shutdown()
            grafana.shutdown()
        }
    }

    @Test
    fun refreshHouseOutpostCookie_checksStaleCookieAndSerializesWithSignOut() = runTest {
        val house = MockWebServer()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val mode = java.util.concurrent.atomic.AtomicReference("initial")
        val housePaths = mutableListOf<String>()
        house.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                synchronized(housePaths) { housePaths += request.path.orEmpty() }
                return when (mode.get()) {
                    "initial" -> MockResponse().setResponseCode(302)
                        .addHeader("Set-Cookie", "authentik_proxy_h1=old; Path=/; Max-Age=14400")
                        .addHeader("Location", "/house")
                    "stale_fail" -> MockResponse().setResponseCode(403)
                    "rotated" -> MockResponse().setResponseCode(302)
                        .addHeader("Set-Cookie", "authentik_proxy_h1=new; Path=/; Max-Age=14400")
                        .addHeader("Location", "/house")
                    "slow_signout" -> {
                        entered.countDown()
                        release.await(5, TimeUnit.SECONDS)
                        MockResponse().setResponseCode(302)
                            .addHeader("Set-Cookie", "authentik_proxy_h1=zombie; Path=/; Max-Age=14400")
                            .addHeader("Location", "/house")
                    }
                    else -> MockResponse().setResponseCode(200).setBody("house-ok")
                }
            }
        }
        house.start()
        try {
            val (manager, jar, _) = newManager()
            val houseCfg = cfg(houseBaseUrl = "http://house.example.com:${house.port}")
            assertTrue(manager.signInWithPasskey(houseCfg).isSuccess)
            assertEquals("old", jar.findCookie("house.example.com", "authentik_proxy_")?.value)
            assertTrue(synchronized(housePaths) { housePaths.any { it.contains("rd=") && it.contains("%2Fhouse") } })

            // When a stale cookie is still in the jar and refresh hits 403, force refresh must return false.
            mode.set("stale_fail")
            assertFalse(manager.refreshHouseOutpostCookie(force = true))

            // When the proxy issues a fresh cookie, force refresh returns true.
            mode.set("rotated")
            assertTrue(manager.refreshHouseOutpostCookie(force = true))
            assertEquals("new", jar.findCookie("house.example.com", "authentik_proxy_")?.value)

            // signOut() waits for an in-flight House refresh so its Set-Cookie cannot survive sign-out.
            mode.set("slow_signout")
            val refreshJob = async(Dispatchers.IO) { manager.refreshHouseOutpostCookie(force = true) }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val signOutJob = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { manager.signOut() }
            assertFalse(signOutJob.isCompleted)
            release.countDown()
            refreshJob.await()
            signOutJob.join()
            assertEquals(null, jar.findCookie("house.example.com", "authentik_proxy_"))
            assertEquals(null, jar.findCookie("authentik.example.com", "authentik_session"))
        } finally {
            release.countDown()
            house.shutdown()
        }
    }
}
