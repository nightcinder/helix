package com.onyxlens.helix.ui

import com.onyxlens.helix.TestSite
import com.onyxlens.helix.core.api.HomelabRepository
import com.onyxlens.helix.core.auth.AuthManager
import com.onyxlens.helix.core.model.AuthError
import com.onyxlens.helix.core.model.AuthPhase
import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.core.model.AuthentikConfig
import com.onyxlens.helix.core.model.DataStatus
import com.onyxlens.helix.core.model.HealthSummary
import com.onyxlens.helix.core.model.HomelabDefaults
import com.onyxlens.helix.core.model.SiteConfig
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.LiveHostMetrics
import com.onyxlens.helix.core.model.MetricsCollectionStatus
import com.onyxlens.helix.core.model.MetricsSummary
import com.onyxlens.helix.core.model.MonitoringSnapshot
import com.onyxlens.helix.core.model.PrometheusHostMetrics
import com.onyxlens.helix.core.model.SnippetExecutionResult
import com.onyxlens.helix.core.model.TermixApiException
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.model.TermixSnippet
import com.onyxlens.helix.core.model.WolDevice
import com.onyxlens.helix.core.model.WolWakeResult
import com.onyxlens.helix.core.api.WsTicket
import com.onyxlens.helix.core.monitoring.MonitoringRepository
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.core.spatial.DisplayEnvironmentProbe
import com.onyxlens.helix.core.spatial.ExternalDisplayDescriptor
import com.onyxlens.helix.core.spatial.UsbDeviceDescriptor
import com.onyxlens.helix.core.spatial.WorkspaceDisplayBackend
import com.onyxlens.helix.ui.state.AccountCheck
import com.onyxlens.helix.ui.state.DashboardViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FakeAuthManager : AuthManager {
    val _sessionState = MutableStateFlow(AuthSessionState())
    override val sessionState: StateFlow<AuthSessionState> = _sessionState.asStateFlow()

    var passkeyCalled = false
    var silentRefreshCalled = false
    var oidcCallbackUriCalled: String? = null
    var signOutCalled = false
    var signOutGate: CompletableDeferred<Unit>? = null

    override suspend fun initialize() {}

    /** How the next sign-in fails. As in the real one, the session says it too. */
    var signInError: AuthError? = null

    /** How the next refreshOutpostCookies fails. Real runStep writes sessionState.lastError too. */
    var refreshOutpostError: AuthError? = null

    override suspend fun signInWithPasskey(config: AuthentikConfig?): Result<AuthSessionState> {
        passkeyCalled = true
        signInError?.let {
            _sessionState.value = _sessionState.value.copy(lastError = it)
            return Result.failure(IllegalStateException(it.message))
        }
        val state = _sessionState.value.copy(
            isAuthenticated = true,
            isDekUnlocked = true,
            username = "user",
        )
        _sessionState.value = state
        return Result.success(state)
    }

    override suspend fun refreshOutpostCookies(force: Boolean): Result<AuthSessionState> {
        silentRefreshCalled = true
        refreshOutpostError?.let {
            _sessionState.value = _sessionState.value.copy(phase = AuthPhase.ERROR, lastError = it)
            return Result.failure(IllegalStateException(it.message))
        }
        return Result.success(_sessionState.value)
    }

    override suspend fun checkDataStatus(): Result<DataStatus> {
        return Result.success(DataStatus(unlocked = true))
    }

    override suspend fun handleDataExpired(): Result<AuthSessionState> {
        return Result.success(_sessionState.value)
    }

    override suspend fun onOidcCallbackUri(callbackUri: String): Result<AuthSessionState> {
        oidcCallbackUriCalled = callbackUri
        val state = _sessionState.value.copy(
            isAuthenticated = true,
            isDekUnlocked = true,
            username = "user",
        )
        _sessionState.value = state
        return Result.success(state)
    }

    override suspend fun updateConfig(config: AuthentikConfig) {
        _sessionState.value = _sessionState.value.copy(config = config)
    }

    override suspend fun signOut() {
        signOutGate?.await()
        signOutCalled = true
        _sessionState.value = AuthSessionState()
    }
}

class FakeHomelabRepository : HomelabRepository {
    val _hosts = MutableStateFlow<List<TermixHost>>(emptyList())
    override val hosts: StateFlow<List<TermixHost>> = _hosts.asStateFlow()

    val _metricsSummary = MutableStateFlow<MetricsSummary?>(null)
    override val metricsSummary: StateFlow<MetricsSummary?> = _metricsSummary.asStateFlow()

    val _healthSummary = MutableStateFlow<HealthSummary?>(null)
    override val healthSummary: StateFlow<HealthSummary?> = _healthSummary.asStateFlow()

    val _liveMetricsByHost = MutableStateFlow<Map<Long, LiveHostMetrics>>(emptyMap())
    override val liveMetricsByHost: StateFlow<Map<Long, LiveHostMetrics>> = _liveMetricsByHost.asStateFlow()

    val _wolDevices = MutableStateFlow<List<WolDevice>>(emptyList())
    override val wolDevices: StateFlow<List<WolDevice>> = _wolDevices.asStateFlow()

    val _snippets = MutableStateFlow<List<TermixSnippet>>(emptyList())
    override val snippets: StateFlow<List<TermixSnippet>> = _snippets.asStateFlow()

    val _isLoading = MutableStateFlow(false)
    override val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    val _lastError = MutableStateFlow<TermixApiException?>(null)
    override val lastError: StateFlow<TermixApiException?> = _lastError.asStateFlow()

    var wakeDeviceCalledWith: Triple<String?, String?, Long?>? = null
    var executeSnippetCalledWith: Pair<Long, Long>? = null
    var executeSnippetGate: CompletableDeferred<Unit>? = null
    var executeSnippetFailure: Throwable? = null

    var dashboardRefreshes = 0
    var dashboardError: TermixApiException? = null

    /** What Termix says to a wake; null sends it. */
    var wakeAnswer: Result<WolWakeResult>? = null

    /** False is a host that answers without any numbers, or not at all. */
    var hasMetrics = true

    override suspend fun refreshDashboard(): Result<Unit> {
        dashboardRefreshes++
        return dashboardError?.let { Result.failure(it) } ?: Result.success(Unit)
    }

    override suspend fun refreshHosts(): Result<List<TermixHost>> = Result.success(_hosts.value)

    override suspend fun refreshHostLiveMetrics(hostId: Long, ensureStarted: Boolean): Result<LiveHostMetrics> {
        if (!hasMetrics) return Result.failure(TermixApiException.HttpError(httpStatus = 404, message = "metrics off"))
        val metrics = LiveHostMetrics(hostId = hostId, cpuPercent = 15.0, memoryPercent = 42.0)
        _liveMetricsByHost.value = _liveMetricsByHost.value + (hostId to metrics)
        return Result.success(metrics)
    }

    override suspend fun heartbeatHostMetrics(hostId: Long): Result<MetricsCollectionStatus> {
        return Result.success(MetricsCollectionStatus(hostId = hostId, started = true, active = true))
    }

    override suspend fun refreshWolDevices(): Result<List<WolDevice>> = Result.success(_wolDevices.value)

    override suspend fun wakeDevice(macAddress: String?, hostName: String?, hostId: Long?): Result<WolWakeResult> {
        wakeDeviceCalledWith = Triple(macAddress, hostName, hostId)
        wakeAnswer?.let { return it }
        return Result.success(
            WolWakeResult(
                success = true,
                deviceName = hostName ?: "Target Host",
                macAddress = macAddress,
                endpointUsed = "/plugin-api/wake-on-lan/devices/wake"
            )
        )
    }

    override suspend fun refreshSnippets(): Result<List<TermixSnippet>> = Result.success(_snippets.value)

    override suspend fun executeSnippet(snippetId: Long, hostId: Long, resolveSecretsFirst: Boolean): Result<SnippetExecutionResult> {
        executeSnippetCalledWith = Pair(snippetId, hostId)
        executeSnippetGate?.await()
        executeSnippetFailure?.let { return Result.failure(it) }
        return Result.success(
            SnippetExecutionResult(
                snippetId = snippetId,
                hostId = hostId,
                success = true,
                exitCode = 0,
                stdout = "uptime: 14 days"
            )
        )
    }

    override suspend fun createWsTicket(): Result<WsTicket> {
        return Result.success(WsTicket(ticket = "test_ticket"))
    }

    override fun clearData() {
        _hosts.value = emptyList()
        _metricsSummary.value = null
        _healthSummary.value = null
        _liveMetricsByHost.value = emptyMap()
        _wolDevices.value = emptyList()
        _snippets.value = emptyList()
    }
}

class FakeDisplayProbe(
    var xrFeaturePresent: Boolean = false,
) : DisplayEnvironmentProbe {
    override fun hasSystemFeature(featureName: String): Boolean {
        return if (featureName == DisplayBackendDetector.FEATURE_XR_API_SPATIAL) xrFeaturePresent else false
    }

    override fun connectedUsbDevices(): List<UsbDeviceDescriptor> = emptyList()

    override fun externalPresentationDisplays(): List<ExternalDisplayDescriptor> = emptyList()
}

@OptIn(ExperimentalCoroutinesApi::class)
class DashboardViewModelTest {
    init {
        TestSite.apply()
    }


    private val testDispatcher = StandardTestDispatcher()
    private lateinit var authManager: FakeAuthManager
    private lateinit var repository: FakeHomelabRepository
    private lateinit var displayProbe: FakeDisplayProbe
    private lateinit var displayDetector: DisplayBackendDetector
    private lateinit var viewModel: DashboardViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        authManager = FakeAuthManager()
        repository = FakeHomelabRepository()
        displayProbe = FakeDisplayProbe(xrFeaturePresent = false)
        displayDetector = DisplayBackendDetector(displayProbe)

        viewModel = DashboardViewModel(
            authManager = authManager,
            repository = repository,
            displayBackendDetector = displayDetector,
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun aSignInAgainThatFails_isOnlySaidOnTheAccountPage() = runTest {
        val auth = FakeAuthManager()
        val vm = DashboardViewModel(auth, FakeHomelabRepository(), DisplayBackendDetector(FakeDisplayProbe()))
        auth.signInError = AuthError.Network("no network")
        vm.signInAgain()
        advanceUntilIdle()
        assertEquals("no network", vm.uiState.value.authState.lastError?.message)
        assertNull("not in the banner as well", vm.uiState.value.errorMessage)

        auth._sessionState.value = auth._sessionState.value.copy(lastError = AuthError.Network("lost"))
        advanceUntilIdle()
        assertEquals("a later failure is news", "lost", vm.uiState.value.errorMessage)
    }

    @Test
    fun aCheckAccountThatFails_isOnlySaidOnTheAccountPage() = runTest {
        val auth = FakeAuthManager().apply {
            _sessionState.value = AuthSessionState(phase = AuthPhase.AUTHENTICATED, isAuthenticated = true)
            refreshOutpostError = AuthError.Network("outpost unreachable")
        }
        val vm = DashboardViewModel(auth, FakeHomelabRepository(), DisplayBackendDetector(FakeDisplayProbe()))
        advanceUntilIdle()
        vm.checkAccount()
        advanceUntilIdle()
        assertEquals("outpost unreachable", vm.uiState.value.accountCheck?.problem)
        assertNull("must not duplicate into top banner", vm.uiState.value.errorMessage)

        auth._sessionState.value = auth._sessionState.value.copy(
            isAuthenticated = false,
            lastError = AuthError.Network("later"),
        )
        advanceUntilIdle()
        assertEquals("later", vm.uiState.value.errorMessage)
    }

    /** Check, sign in again before the answer, check once more: the answers come back in the wrong order as well. */
    @Test
    fun anAnswerToAnEarlierCheck_isNotTakenForThisOne() = runTest {
        for (order in listOf(listOf(0, 1), listOf(1, 0))) {
            val replies = List(2) { CompletableDeferred<Result<DataStatus>>() }
            var asked = 0
            val manager = object : AuthManager by authManager {
                override suspend fun checkDataStatus(): Result<DataStatus> = replies[asked++].await()
            }
            authManager._sessionState.value = AuthSessionState(phase = AuthPhase.AUTHENTICATED, isAuthenticated = true)
            val model = DashboardViewModel(manager, repository, displayDetector)
            advanceUntilIdle()
            model.checkAccount()
            advanceUntilIdle()
            for (phase in listOf(AuthPhase.AUTHENTICATING_PASSKEY, AuthPhase.AUTHENTICATED)) {
                authManager._sessionState.update { it.copy(phase = phase) }
                advanceUntilIdle()
            }
            assertNull("the sign-in is another one", model.uiState.value.accountCheck)
            model.checkAccount()
            advanceUntilIdle()

            for (reply in order) {
                // The first one says locked, the second one unlocked.
                replies[reply].complete(Result.success(DataStatus(unlocked = reply == 1)))
                advanceUntilIdle()
                val now = model.uiState.value.accountCheck
                val answered = replies[1].isCompleted
                assertEquals("$order, after $reply", AccountCheck(!answered, true.takeIf { answered }), now)
            }
        }
    }

    @Test
    fun signInAgain_slowPressedTwiceAndSignedOutMeanwhile_cancelsAndDoesNotReSignIn() = runTest {
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        val manager = object : AuthManager by authManager {
            override suspend fun signInWithPasskey(config: AuthentikConfig?): Result<AuthSessionState> {
                calls++
                gate.await()
                val authed = AuthSessionState(phase = AuthPhase.AUTHENTICATED, isAuthenticated = true)
                authManager._sessionState.value = authed
                return Result.success(authed)
            }
        }
        authManager._sessionState.value = AuthSessionState(phase = AuthPhase.AUTHENTICATED, isAuthenticated = true)
        val model = DashboardViewModel(manager, repository, displayDetector)
        advanceUntilIdle()

        model.signInAgain()
        model.signInAgain()
        advanceUntilIdle()
        assertEquals("double press ignored while slow", 1, calls)
        assertTrue(model.uiState.value.signingInAgain)

        model.signOut()
        advanceUntilIdle()
        assertEquals(false, model.uiState.value.signingInAgain)
        assertEquals(false, model.uiState.value.authState.isAuthenticated)

        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals("cancelled sign-in must not re-authenticate", false, model.uiState.value.authState.isAuthenticated)
    }

    @Test
    fun checkAccount_slowPressedTwiceAndSignedOutMeanwhile_cancelsBeforeDataStatus() = runTest {
        val gate = CompletableDeferred<Unit>()
        var refreshes = 0
        var dataChecks = 0
        val manager = object : AuthManager by authManager {
            override suspend fun refreshOutpostCookies(force: Boolean): Result<AuthSessionState> {
                refreshes++
                gate.await()
                return Result.success(authManager._sessionState.value)
            }

            override suspend fun checkDataStatus(): Result<DataStatus> {
                dataChecks++
                return Result.success(DataStatus(unlocked = true))
            }
        }
        authManager._sessionState.value = AuthSessionState(phase = AuthPhase.AUTHENTICATED, isAuthenticated = true)
        val model = DashboardViewModel(manager, repository, displayDetector)
        advanceUntilIdle()

        model.checkAccount()
        model.checkAccount()
        advanceUntilIdle()
        assertEquals(1, refreshes)
        assertEquals(true, model.uiState.value.accountCheck?.running)

        // Signed out from another window.
        authManager._sessionState.value = AuthSessionState()
        advanceUntilIdle()
        gate.complete(Unit)
        advanceUntilIdle()
        assertNull(model.uiState.value.accountCheck)
        assertEquals("must not query data-status after sign-out", 0, dataChecks)
    }

    @Test
    fun wakeDefaultHost_wakesConfiguredQuickWakeHost() = runTest {
        viewModel.wakeDefaultHost()
        advanceUntilIdle()
        assertEquals(Triple(TestSite.WOL_MAC, "workstation", null), repository.wakeDeviceCalledWith)
    }

    @Test
    fun wakeDefaultHost_withoutConfigurationReportsErrorAndDoesNotWake() = runTest {
        SiteConfig.wolHost = ""
        SiteConfig.wolMac = ""
        try {
            viewModel.wakeDefaultHost()
            advanceUntilIdle()
            assertEquals(null, repository.wakeDeviceCalledWith)
            assertEquals("No Wake-on-LAN host configured", viewModel.uiState.value.errorMessage)
        } finally {
            TestSite.apply()
        }
    }
    @Test
    fun initialState_hasDefaultBackendAndSignedOut() = runTest {
        advanceUntilIdle()
        val state = viewModel.uiState.value
        assertEquals(WorkspaceDisplayBackend.Standard2D, state.displayBackend)
        assertEquals(false, state.authState.isAuthenticated)
    }

    @Test
    fun displayBackendDetector_updatesWhenXrPresent() = runTest {
        displayProbe.xrFeaturePresent = true
        viewModel.detectDisplayBackend()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.displayBackend is WorkspaceDisplayBackend.AndroidXrSpatial)
    }

    @Test
    fun signInWithPasskey_updatesAuthenticatedState() = runTest {
        viewModel.signInWithPasskey()
        advanceUntilIdle()

        assertTrue(authManager.passkeyCalled)
        assertTrue(viewModel.uiState.value.authState.isAuthenticated)
        assertEquals("user", viewModel.uiState.value.authState.username)
    }

    @Test
    fun onOidcCallbackUri_handlesIntentAndAuthenticates() = runTest {
        val oidcUri = "termix-mobile://oidc-callback?code=xyz"
        viewModel.onOidcCallbackUri(oidcUri)
        advanceUntilIdle()

        assertEquals(oidcUri, authManager.oidcCallbackUriCalled)
        assertTrue(viewModel.uiState.value.authState.isAuthenticated)
    }

    @Test
    fun hostSelection_andDynamicWolWake_resolvesCorrectDevice() = runTest {
        val workstationHost = TermixHost(
            id = 42L,
            name = "workstation",
            ip = "192.0.2.50",
            status = HostStatus.OFFLINE,
            macAddress = HomelabDefaults.WOL_MAC,
        )
        repository._hosts.value = listOf(workstationHost)
        advanceUntilIdle()

        assertEquals(42L, viewModel.uiState.value.selectedHostId)

        viewModel.wakeHost(workstationHost)
        advanceUntilIdle()

        val wakeTarget = repository.wakeDeviceCalledWith
        assertNotNull(wakeTarget)
        assertEquals(HomelabDefaults.WOL_MAC, wakeTarget?.first)
        assertEquals(true, viewModel.uiState.value.wolStatus?.success)
    }

    @Test
    fun executeSnippet_runsSnippetAgainstSelectedHost() = runTest {
        val host = TermixHost(id = 10L, name = "core", ip = "192.0.2.10")
        val snippet = TermixSnippet(id = 101L, name = "Check Uptime", command = "uptime")
        repository._hosts.value = listOf(host)
        repository._snippets.value = listOf(snippet)
        advanceUntilIdle()

        viewModel.selectHost(10L)
        viewModel.executeSnippet(101L, 10L)
        advanceUntilIdle()

        assertEquals(Pair(101L, 10L), repository.executeSnippetCalledWith)
        assertNotNull(viewModel.uiState.value.lastSnippetOutput)
        assertEquals(true, viewModel.uiState.value.lastSnippetOutput?.success)
    }

    @Test
    fun signOut_clearsDataAndSession() = runTest {
        viewModel.signInWithPasskey()
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.authState.isAuthenticated)

        viewModel.signOut()
        advanceUntilIdle()

        assertTrue(authManager.signOutCalled)
        assertEquals(false, viewModel.uiState.value.authState.isAuthenticated)
    }

    @Test
    fun monitoringMerge_populatesDiskGpuEsxiMetricsAndResolvesUnknownHostStatuses() = runTest {
        val fakeMonitoring = FakeMonitoringRepository()
        val vmWithMonitoring = DashboardViewModel(
            authManager = authManager,
            repository = repository,
            displayBackendDetector = displayDetector,
            monitoringRepository = fakeMonitoring,
        )

        repository._hosts.value = listOf(
            TermixHost(id = 1L, name = "core", ip = "192.0.2.10", status = HostStatus.ONLINE),
            TermixHost(id = 2L, name = "desktop", ip = "192.0.2.20", status = HostStatus.UNKNOWN),
            TermixHost(id = 3L, name = "server1", ip = "192.0.2.30", status = HostStatus.UNKNOWN),
            TermixHost(id = 4L, name = "workstation", ip = "192.0.2.40", status = HostStatus.UNKNOWN),
        )
        // Termix live metrics for core lacks disk and GPU
        repository._liveMetricsByHost.value = mapOf(
            1L to LiveHostMetrics(hostId = 1L, hostName = "core", cpuPercent = 20.0, memoryPercent = 55.0),
        )
        fakeMonitoring._snapshot.value = MonitoringSnapshot(
            hostMetricsByKey = mapOf(
                "core" to PrometheusHostMetrics(
                    hostKey = "core",
                    instanceLabel = "docker-host",
                    isUp = true,
                    diskPercent = 64.0,
                    diskUsedBytes = 640_000_000_000L,
                    diskTotalBytes = 1_000_000_000_000L,
                    gpuUtilizationPercent = 38.0,
                    gpuTemperatureCelsius = 52.0,
                ),
                "desktop" to PrometheusHostMetrics(
                    hostKey = "desktop",
                    instanceLabel = "desktop",
                    isUp = true,
                    cpuPercent = 12.0,
                    memoryPercent = 44.0,
                    diskPercent = 71.5,
                    diskUsedBytes = 1_430_000_000_000L,
                    diskTotalBytes = 2_000_000_000_000L,
                ),
                "server1" to PrometheusHostMetrics(
                    hostKey = "server1",
                    instanceLabel = "vcenter",
                    isUp = true,
                    cpuPercent = 9.5,
                    memoryPercent = 41.0,
                    uptimeSeconds = 500_000L,
                ),
            ),
            hostUpByKey = mapOf(
                "core" to true,
                "desktop" to true,
                "server1" to true,
                "workstation" to false,
            ),
            lastUpdatedEpochMs = 1_763_940_000_000L,
        )

        advanceUntilIdle()

        val state = vmWithMonitoring.uiState.value
        val byId = state.hosts.associateBy { it.id }

        // No more grey UNKNOWN dots!
        assertEquals(HostStatus.ONLINE, byId[1L]?.status)
        assertEquals(HostStatus.ONLINE, byId[2L]?.status)
        assertEquals(HostStatus.ONLINE, byId[3L]?.status)
        assertEquals(HostStatus.OFFLINE, byId[4L]?.status)

        // core retains Termix CPU/RAM and gains Prometheus Disk + GPU
        val coreMetrics = state.liveMetrics[1L]
        assertNotNull(coreMetrics)
        assertEquals(20.0, coreMetrics!!.cpuPercent!!, 0.01)
        assertEquals(64.0, coreMetrics.diskPercent!!, 0.01)
        assertEquals(640_000_000_000L, coreMetrics.diskUsedBytes)
        assertEquals(1, coreMetrics.gpus.size)
        assertEquals(38.0, coreMetrics.gpus.first().utilizationPercent!!, 0.01)

        // desktop and server1 receive full Prometheus metrics including Disk C: and ESXi uptime
        val desktopMetrics = state.liveMetrics[2L]
        assertNotNull(desktopMetrics)
        assertEquals(71.5, desktopMetrics!!.diskPercent!!, 0.01)

        val r440Metrics = state.liveMetrics[3L]
        assertNotNull(r440Metrics)
        assertEquals(9.5, r440Metrics!!.cpuPercent!!, 0.01)
        assertEquals(500_000L, r440Metrics.uptimeSeconds)

        // refreshHomelabData invokes monitoringRepository.refresh
        vmWithMonitoring.refreshHomelabData()
        advanceUntilIdle()
        assertEquals(1, fakeMonitoring.refreshCalls)
        assertEquals("a press may log in again", 1, fakeMonitoring.loginRetries)
        vmWithMonitoring.refreshHostStatus()
        vmWithMonitoring.refreshHomelabData(asked = false)
        advanceUntilIdle()
        assertEquals(1, fakeMonitoring.loginRetries)
    }

    @Test
    fun aRenewedSignIn_isNoPress() = runTest {
        val fakeMonitoring = FakeMonitoringRepository()
        DashboardViewModel(authManager, repository, displayDetector, monitoringRepository = fakeMonitoring)
        authManager._sessionState.value = AuthSessionState(isAuthenticated = true)
        advanceUntilIdle()
        assertTrue(fakeMonitoring.refreshCalls > 0)
        assertEquals(0, fakeMonitoring.loginRetries)
    }

    @Test
    fun monitoringMerge_nonLinuxZeroTermixSampleDoesNotClobberPrometheusTelemetry() = runTest {
        val fakeMonitoring = FakeMonitoringRepository()
        repository._hosts.value = listOf(
            TermixHost(id = 2L, name = "desktop", ip = "192.0.2.20", status = HostStatus.ONLINE),
            TermixHost(id = 3L, name = "server1", ip = "192.0.2.30", status = HostStatus.ONLINE),
        )
        // Simulate Termix /proc probe on Windows (desktop) and ESXi (server1) returning 0s
        repository._liveMetricsByHost.value = mapOf(
            2L to LiveHostMetrics(
                hostId = 2L,
                hostName = "desktop",
                cpuPercent = 0.0,
                memoryPercent = null,
                memoryUsedBytes = 0L,
                memoryTotalBytes = 0L,
                diskUsedBytes = 0L,
                diskTotalBytes = 0L,
                uptimeSeconds = 0L,
            ),
            3L to LiveHostMetrics(
                hostId = 3L,
                hostName = "server1",
                cpuPercent = 0.0,
                memoryUsedBytes = 0L,
                memoryTotalBytes = 0L,
                uptimeSeconds = 0L,
            ),
        )
        fakeMonitoring._snapshot.value = MonitoringSnapshot(
            hostMetricsByKey = mapOf(
                "desktop" to PrometheusHostMetrics(
                    hostKey = "desktop",
                    instanceLabel = "desktop",
                    isUp = true,
                    cpuPercent = 27.5,
                    memoryPercent = 50.0,
                    memoryUsedBytes = 17_179_869_184L,
                    memoryTotalBytes = 34_359_738_368L,
                    diskPercent = 72.0,
                    diskUsedBytes = 1_440_000_000_000L,
                    diskTotalBytes = 2_000_000_000_000L,
                ),
                "server1" to PrometheusHostMetrics(
                    hostKey = "server1",
                    instanceLabel = "vcenter",
                    isUp = true,
                    cpuPercent = 14.2,
                    memoryPercent = 48.0,
                    uptimeSeconds = 864_000L,
                ),
            ),
        )

        val vm = DashboardViewModel(
            authManager = authManager,
            repository = repository,
            displayBackendDetector = displayDetector,
            monitoringRepository = fakeMonitoring,
        )
        // Cold-start refresh before selectedHostId is populated refreshes first host
        vm.refreshHomelabData()
        advanceUntilIdle()

        // Even if refreshHostLiveMetrics wrote another sample, simulate non-Linux 0 sample on selectHost(3L)
        repository._liveMetricsByHost.value = repository._liveMetricsByHost.value + (
            2L to LiveHostMetrics(
                hostId = 2L,
                hostName = "desktop",
                cpuPercent = 0.0,
                memoryUsedBytes = 0L,
                memoryTotalBytes = 0L,
                diskUsedBytes = 0L,
                diskTotalBytes = 0L,
                uptimeSeconds = 0L,
            )
        )
        advanceUntilIdle()

        val desktop = vm.uiState.value.liveMetrics[2L]!!
        assertEquals(27.5, desktop.cpuPercent!!, 0.01)
        assertEquals(50.0, desktop.memoryPercent!!, 0.01)
        assertEquals(17_179_869_184L, desktop.memoryUsedBytes)
        assertEquals(34_359_738_368L, desktop.memoryTotalBytes)
        assertEquals(72.0, desktop.diskPercent!!, 0.01)
        assertEquals(2_000_000_000_000L, desktop.diskTotalBytes)

        val server1 = vm.uiState.value.liveMetrics[3L]!!
        assertEquals(14.2, server1.cpuPercent!!, 0.01)
        assertEquals(48.0, server1.memoryPercent!!, 0.01)
        assertEquals(864_000L, server1.uptimeSeconds)
    }
}

class FakeMonitoringRepository : MonitoringRepository {
    val _snapshot = MutableStateFlow(MonitoringSnapshot())
    override val snapshot: StateFlow<MonitoringSnapshot> = _snapshot.asStateFlow()

    val _isLoading = MutableStateFlow(false)
    override val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    var refreshCalls = 0
    var loginRetries = 0

    /** What a refresh finds; null when nothing has changed. */
    var onRefresh: (() -> MonitoringSnapshot)? = null

    override fun retryLogins() {
        loginRetries++
    }

    override suspend fun refresh(hosts: List<TermixHost>, wolDevices: List<WolDevice>): Result<MonitoringSnapshot> {
        refreshCalls++
        onRefresh?.let { _snapshot.value = it() }
        return Result.success(_snapshot.value)
    }

    override fun clearData() {
        _snapshot.value = MonitoringSnapshot()
    }
}
