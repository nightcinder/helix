package com.onyxlens.helix.di

import android.app.Application
import android.content.Intent
import com.onyxlens.helix.api.DockerApiClient
import com.onyxlens.helix.api.HomelabRepositoryImpl
import com.onyxlens.helix.api.SelkiesApiClient
import com.onyxlens.helix.api.SftpApiClient
import com.onyxlens.helix.api.TermixApiClient
import com.onyxlens.helix.api.WorkspaceTreeRepositoryImpl
import com.onyxlens.helix.BuildConfig
import com.onyxlens.helix.auth.AuthentikPasskeyAuthManager
import com.onyxlens.helix.auth.CredentialManagerPasskeyRequester
import com.onyxlens.helix.auth.CryptoStore
import com.onyxlens.helix.auth.DataExpiredListener
import com.onyxlens.helix.auth.EncryptedCookieJar
import com.onyxlens.helix.auth.OutpostReauthInterceptor
import com.onyxlens.helix.auth.TermixAuthInterceptor
import com.onyxlens.helix.auth.TermixSessionStore
import com.onyxlens.helix.auth.TinkCryptoStore
import com.onyxlens.helix.auth.migrateLegacyMediaKeys
import com.onyxlens.helix.auth.toHostOrSelf
import com.onyxlens.helix.clipboard.AndroidClipboardAdapter
import com.onyxlens.helix.clipboard.UnifiedClipboardBridge
import com.onyxlens.helix.core.api.DockerApi
import com.onyxlens.helix.core.api.HomelabRepository
import com.onyxlens.helix.core.api.DesktopProxyFactory
import com.onyxlens.helix.core.api.SelkiesApi
import com.onyxlens.helix.core.api.SftpApi
import com.onyxlens.helix.core.api.TermixApi
import com.onyxlens.helix.core.api.WorkspaceTreeRepository
import com.onyxlens.helix.core.auth.ActivityProvider
import com.onyxlens.helix.core.auth.AuthManager
import com.onyxlens.helix.core.auth.TokenProvider
import com.onyxlens.helix.core.auth.WeakReferenceActivityProvider
import com.onyxlens.helix.selkies.OkHttpSelkiesUpstream
import com.onyxlens.helix.selkies.SelkiesLocalProxy
import com.onyxlens.helix.core.model.SiteConfig
import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.monitoring.MonitoringRepository
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.core.stream.ClipboardBridge
import com.onyxlens.helix.core.stream.MoonlightStreamClient
import com.onyxlens.helix.core.terminal.TerminalTransport
import com.onyxlens.helix.house.BridgeHouseSource
import com.onyxlens.helix.house.HouseSource
import com.onyxlens.helix.monitoring.DiunLogAlertSource
import com.onyxlens.helix.monitoring.GrafanaAlertsClient
import com.onyxlens.helix.monitoring.MonitoringRepositoryImpl
import com.onyxlens.helix.monitoring.PrometheusApiClient
import com.onyxlens.helix.media.youtube.SponsorBlockClient
import com.onyxlens.helix.spatial.UrxrPresentationManager
import com.onyxlens.helix.spotify.AndroidLocalSessionSource
import com.onyxlens.helix.spotify.DataStoreSpotifyPreferencesStore
import com.onyxlens.helix.spotify.SpotifyPreferencesStore
import com.onyxlens.helix.spotify.LocalSpotifyPlayer
import com.onyxlens.helix.spotify.SpotifyAuthService
import com.onyxlens.helix.spotify.SpotifyClientConfig
import com.onyxlens.helix.spotify.SpotifyWebApi
import com.onyxlens.helix.stream.DualPathMoonlightClient
import com.onyxlens.helix.stream.MoonlightNativeBridge
import com.onyxlens.helix.stream.StreamRoutes
import com.onyxlens.helix.stream.TailnetStreamTarget
import com.onyxlens.helix.tailnet.AndroidNetworkChangeSource
import com.onyxlens.helix.tailnet.HomeNetworkMonitor
import com.onyxlens.helix.tailnet.HomeRouteRouter
import com.onyxlens.helix.tailnet.HomeRoutingDns
import com.onyxlens.helix.tailnet.HomeRoutingInterceptor
import com.onyxlens.helix.tailnet.HomeRoutingSocketFactory
import com.onyxlens.helix.tailnet.HomeServiceHosts
import com.onyxlens.helix.tailnet.LOOPBACK
import com.onyxlens.helix.tailnet.TailnetNode
import com.onyxlens.helix.tailnet.TailnetStatus
import com.onyxlens.helix.ui.panels.NetworkLocation
import com.onyxlens.helix.ui.panels.NetworkLocationClassifier
import com.onyxlens.helix.stream.nv.DefaultNvGateway
import com.onyxlens.helix.stream.nv.NvIdentityStore
import com.onyxlens.helix.terminal.TermixWebSocketTerminalTransport
import com.onyxlens.helix.testmode.TestMode
import com.onyxlens.helix.ui.layout.CockpitLayoutManager
import com.onyxlens.helix.ui.layout.DataStoreCockpitLayoutStore
import com.onyxlens.helix.ui.state.endSignedInSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Dependency injection container interface for Helix.
 */
interface AppContainer {
    val activityProvider: ActivityProvider
    val authManager: AuthManager
    val tokenProvider: TokenProvider
    val termixApi: TermixApi
    val selkiesApi: SelkiesApi
    val desktopProxyFactory: DesktopProxyFactory
    val homelabRepository: HomelabRepository
    val displayBackendDetector: DisplayBackendDetector

    // Phase 2 DI components
    val terminalTransport: TerminalTransport
    val dockerApi: DockerApi
    val sftpApi: SftpApi
    val workspaceTreeRepository: WorkspaceTreeRepository

    // Phase 3 DI components
    val moonlightNativeBridge: MoonlightNativeBridge
    val moonlightStreamClient: MoonlightStreamClient
    val tailnetStatus: StateFlow<TailnetStatus>
    val networkLocation: StateFlow<NetworkLocation>
    val clipboardBridge: ClipboardBridge

    fun refreshNetworkLocation() {}

    // Phase 4 DI components
    val urxrPresentationManager: UrxrPresentationManager

    // Monitoring DI component (Prometheus + Grafana + Diun)
    val monitoringRepository: MonitoringRepository

    // Runtime cockpit layout mode (Panels <-> Tree)
    val cockpitLayoutManager: CockpitLayoutManager

    // Spotify (OAuth2 PKCE)
    val spotifyClientConfig: SpotifyClientConfig
    val spotifyAuthService: SpotifyAuthService
    val spotifyWebApi: SpotifyWebApi
    val localSpotifyPlayer: LocalSpotifyPlayer
    val spotifyPreferencesStore: SpotifyPreferencesStore
    val sponsorBlockClient: SponsorBlockClient

    /** False: House has no place in any layout. */
    val houseEnabled: Boolean

    /** What the House window shows and sets. Null: nothing connects this app to a house yet, and the window says so. */
    val houseSource: HouseSource?

    companion object {
        /**
         * [launchIntent] is the intent of the first activity. Only debug builds read it, to start the signed-in
         * test mode (`TestMode`); release builds ignore it.
         */
        fun create(application: Application, launchIntent: Intent? = null): AppContainer {
            return TestMode.wrap(DefaultAppContainer(application), application, launchIntent)
        }
    }

}

/**
 * An extension, not a member: test mode wraps the container by delegation, and a member would end the real
 * clients instead of the ones test mode overrides.
 */
suspend fun AppContainer.endSignedInSession() =
    endSignedInSession(moonlightStreamClient, terminalTransport, workspaceTreeRepository)

class DefaultAppContainer(
    private val application: Application,
) : AppContainer {

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override val activityProvider: ActivityProvider by lazy {
        WeakReferenceActivityProvider()
    }

    override val displayBackendDetector: DisplayBackendDetector by lazy {
        DisplayBackendDetector(application)
    }

    private val cryptoStore by lazy {
        TinkCryptoStore(application).also { store ->
            applicationScope.launch(Dispatchers.IO) {
                runCatching { migrateLegacyMediaKeys(store) }
            }
        }
    }

    private val cookieJar by lazy {
        EncryptedCookieJar(cryptoStore)
    }

    private val sessionStore by lazy {
        TermixSessionStore(cryptoStore)
    }

    private val termixAuthInterceptor by lazy {
        TermixAuthInterceptor(
            session = sessionStore,
        )
    }

    private val outpostReauthInterceptorLazy: Lazy<OutpostReauthInterceptor> = lazy {
        val houseHost = SiteConfig.HOUSE_URL.toHostOrSelf().trim().lowercase(Locale.US)
        OutpostReauthInterceptor(
            protectedHosts = {
                setOfNotNull(
                    sessionStore.config().termixBaseUrl.toHostOrSelf().trim().lowercase(Locale.US)
                        .takeIf { it.isNotBlank() },
                    houseHost.takeIf { it.isNotBlank() },
                )
            },
            authentikHost = { sessionStore.config().authentikBaseUrl.toHostOrSelf().trim().lowercase(Locale.US) },
            refreshOutposts = {
                runBlocking { authentikPasskeyAuthManager.refreshOutpostCookies(force = true).isSuccess }
            },
            refreshForHost = { host ->
                val normalized = host.trim().lowercase(Locale.US)
                if (houseHost.isNotBlank() && normalized == houseHost) {
                    runBlocking { authentikPasskeyAuthManager.refreshHouseOutpostCookie(force = true) }
                } else {
                    runBlocking { authentikPasskeyAuthManager.refreshOutpostCookies(force = true).isSuccess }
                }
            },
        )
    }

    private val outpostReauthInterceptor: OutpostReauthInterceptor
        get() = outpostReauthInterceptorLazy.value

    private val homeConnectionPool = ConnectionPool()

    private val tailnet by lazy {
        TailnetNode(
            host = BuildConfig.HELIX_TAILNET_STREAM_HOST,
            homeHost = BuildConfig.HELIX_TAILNET_HOME_HOST,
            stateDir = application.noBackupFilesDir.resolve("tsnet"),
            scope = applicationScope,
        )
    }

    override val tailnetStatus get() = tailnet.state

    private fun currentHomeServiceHosts(): HomeServiceHosts {
        val cfg = sessionStore.config()
        return HomeServiceHosts.fromUrls(
            termixUrl = cfg.termixBaseUrl,
            authentikUrl = cfg.authentikBaseUrl,
            prometheusUrl = cfg.prometheusBaseUrl,
            grafanaUrl = cfg.grafanaBaseUrl,
            houseUrl = SiteConfig.HOUSE_URL,
        )
    }

    private val activeNetworkDnsResolver by lazy {
        AndroidNetworkChangeSource.activeNetworkResolver(application)
    }

    private val homeNetworkMonitor: HomeNetworkMonitor by lazy {
        HomeNetworkMonitor(
            classifierProvider = {
                val hosts = currentHomeServiceHosts().candidateLanHosts()
                    .ifEmpty { NetworkLocationClassifier.DEFAULT_HOSTS }
                NetworkLocationClassifier(
                    hosts = hosts,
                    resolver = activeNetworkDnsResolver,
                )
            },
            networkChanges = AndroidNetworkChangeSource.changes(application),
            tailnet = tailnet,
            scope = applicationScope,
            onEvictConnections = { homeConnectionPool.evictAll() },
            onReconnectTerminals = {
                if (outpostReauthInterceptorLazy.isInitialized()) {
                    outpostReauthInterceptorLazy.value.clearBackoff()
                }
                if (authentikPasskeyAuthManagerLazy.isInitialized()) {
                    authentikPasskeyAuthManagerLazy.value.clearRecoveryBackoff()
                }
                if (terminalTransportLazy.isInitialized()) {
                    terminalTransportLazy.value.onNetworkChanged()
                }
                if (bridgeHouseSourceLazy.isInitialized()) {
                    bridgeHouseSourceLazy.value.onNetworkChanged()
                }
            },
            onTailnetReadyOffLan = {
                if (outpostReauthInterceptorLazy.isInitialized()) {
                    outpostReauthInterceptorLazy.value.clearBackoff()
                }
                if (authentikPasskeyAuthManagerLazy.isInitialized()) {
                    authentikPasskeyAuthManagerLazy.value.clearRecoveryBackoff()
                    if (authentikPasskeyAuthManagerLazy.value.sessionState.value.isAuthenticated) {
                        authentikPasskeyAuthManagerLazy.value.refreshOutpostCookies(force = false)
                    }
                }
                if (bridgeHouseSourceLazy.isInitialized()) {
                    bridgeHouseSourceLazy.value.onNetworkChanged()
                }
            },
        ).also { it.start() }
    }

    override val networkLocation: StateFlow<NetworkLocation>
        get() = homeNetworkMonitor.location

    override fun refreshNetworkLocation() {
        homeNetworkMonitor.refreshNow()
    }

    private val homeRouteRouter by lazy {
        HomeRouteRouter(
            hostsProvider = ::currentHomeServiceHosts,
            locationProvider = { homeNetworkMonitor.location.value },
            ensureLocationChecked = { homeNetworkMonitor.awaitInitialLocationBlocking() },
            tailnet = tailnet,
        )
    }

    private val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionPool(homeConnectionPool)
            .cookieJar(cookieJar)
            .dns(HomeRoutingDns(homeRouteRouter))
            .socketFactory(HomeRoutingSocketFactory { homeRouteRouter.currentTsnetPort() })
            .addInterceptor(HomeRoutingInterceptor(homeRouteRouter))
            // First auth interceptor, so a retried request goes back through the Termix auth interceptor below.
            .addInterceptor(outpostReauthInterceptor)
            .addInterceptor(termixAuthInterceptor)
            // keep idle WebSockets (SSH tabs behind Cloudflare, ~100 s idle limit) alive
            .pingInterval(25, TimeUnit.SECONDS)
            .build()
    }

    private val passkeyRequester by lazy {
        CredentialManagerPasskeyRequester(activityProvider)
    }

    private val authentikPasskeyAuthManagerLazy: Lazy<AuthentikPasskeyAuthManager> = lazy {
        AuthentikPasskeyAuthManager(
            httpClient = okHttpClient,
            cookieJar = cookieJar,
            session = sessionStore,
            passkeyRequester = passkeyRequester,
            onSessionReset = {
                if (outpostReauthInterceptorLazy.isInitialized()) {
                    outpostReauthInterceptorLazy.value.clearBackoff()
                }
            },
        ).also { authMgr ->
            termixAuthInterceptor.listener = DataExpiredListener {
                applicationScope.launch {
                    authMgr.handleDataExpired()
                }
            }
            applicationScope.launch {
                authMgr.initialize()
                homeNetworkMonitor.refreshNow()
            }
        }
    }

    private val authentikPasskeyAuthManager: AuthentikPasskeyAuthManager
        get() = authentikPasskeyAuthManagerLazy.value

    override val authManager: AuthManager
        get() = authentikPasskeyAuthManager

    override val tokenProvider: TokenProvider
        get() = authentikPasskeyAuthManager

    override val termixApi: TermixApi by lazy {
        TermixApiClient(
            client = okHttpClient,
            baseUrlProvider = {
                sessionStore.config().termixBaseUrl
            }
        )
    }

    override val homelabRepository: HomelabRepository by lazy {
        HomelabRepositoryImpl(api = termixApi)
    }

    override val selkiesApi: SelkiesApi by lazy {
        SelkiesApiClient(
            client = okHttpClient,
            baseUrlProvider = {
                sessionStore.config().termixBaseUrl
            },
        )
    }

    private val selkiesProxyClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    override val desktopProxyFactory: DesktopProxyFactory = DesktopProxyFactory { token, onFailure ->
        val upstream = OkHttpSelkiesUpstream(
            client = selkiesProxyClient,
            baseUrlProvider = {
                sessionStore.config().termixBaseUrl
            },
            isAuthHost = { host -> host.equals(currentHomeServiceHosts().authentikHost, ignoreCase = true) },
        )
        SelkiesLocalProxy(token, upstream, onFailure)
    }

    // Phase 2 components wiring
    private val terminalTransportLazy = lazy {
        TermixWebSocketTerminalTransport(
            client = okHttpClient,
            termixApi = termixApi,
            baseUrlProvider = {
                sessionStore.config().termixBaseUrl
            },
            onDataExpiredReauth = { authentikPasskeyAuthManager.onDataExpired().isSuccess },
        )
    }

    override val terminalTransport: TerminalTransport
        get() = terminalTransportLazy.value

    override val dockerApi: DockerApi by lazy {
        DockerApiClient(
            client = okHttpClient,
            baseUrlProvider = {
                sessionStore.config().termixBaseUrl
            }
        )
    }

    override val sftpApi: SftpApi by lazy {
        SftpApiClient(
            client = okHttpClient,
            baseUrlProvider = {
                sessionStore.config().termixBaseUrl
            }
        )
    }

    override val workspaceTreeRepository: WorkspaceTreeRepository by lazy {
        WorkspaceTreeRepositoryImpl(
            dockerApi = dockerApi,
            sftpApi = sftpApi,
        )
    }

    // Phase 3 components wiring
    override val moonlightNativeBridge: MoonlightNativeBridge by lazy {
        MoonlightNativeBridge()
    }

    private val streamIdentities by lazy { NvIdentityStore(cryptoStore) }

    private val streamRoutes by lazy {
        StreamRoutes(
            directGateway = DefaultNvGateway(streamIdentities),
            tailnetGateway = DefaultNvGateway(streamIdentities, connectHost = LOOPBACK),
            tailnet = tailnet,
            tailnetTarget = TailnetStreamTarget(
                hostIp = SiteConfig.STREAM_HOST,
                tailnetHost = BuildConfig.HELIX_TAILNET_STREAM_HOST,
                name = SiteConfig.STREAM_HOST_NAME,
            ),
        )
    }

    override val moonlightStreamClient: MoonlightStreamClient by lazy {
        DualPathMoonlightClient(
            nativeBridge = moonlightNativeBridge,
            routes = streamRoutes,
            identityStore = streamIdentities,
        )
    }

    override val clipboardBridge: ClipboardBridge by lazy {
        UnifiedClipboardBridge(
            clipboardAdapter = AndroidClipboardAdapter(application),
            terminalTransport = terminalTransport,
            activeTabProvider = { workspaceTreeRepository.activeTerminalTabId.value },
            routes = streamRoutes,
            streamConfigProvider = {
                val stream = moonlightStreamClient.state.value
                StreamConfig(
                    hostIp = stream.targetHostIp.ifBlank { StreamConfig.DEFAULT_HOST_IP },
                    transportMode = stream.activeTransport.takeIf {
                        stream.status == StreamConnectionStatus.Connected && it.inApp
                    } ?: StreamTransportMode.AUTO,
                )
            },
            canAutoPushProvider = {
                val stream = moonlightStreamClient.state.value
                stream.status == StreamConnectionStatus.Connected && stream.activeTransport.inApp
            },
            bridgeScope = applicationScope,
        )
    }

    // Phase 4 components wiring

    override val urxrPresentationManager: UrxrPresentationManager by lazy {
        UrxrPresentationManager(context = application, backendDetector = displayBackendDetector)
    }

    // Monitoring components wiring (bounded timeouts so off-LAN drops never stall UI loading)
    private val monitoringHttpClient by lazy {
        okHttpClient.newBuilder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    private val prometheusApiClient by lazy {
        PrometheusApiClient(
            client = monitoringHttpClient,
            baseUrlProvider = { sessionStore.config().prometheusBaseUrl },
        )
    }

    private val grafanaAlertsClient by lazy {
        GrafanaAlertsClient(
            client = monitoringHttpClient,
            baseUrlProvider = { sessionStore.config().grafanaBaseUrl },
        )
    }

    private val diunLogAlertSource by lazy {
        DiunLogAlertSource(
            dockerApi = dockerApi,
            existingSessionIdProvider = { hostId ->
                workspaceTreeRepository.dockerSessionsByHost.value[hostId]?.sessionId
            },
        )
    }

    override val monitoringRepository: MonitoringRepository by lazy {
        MonitoringRepositoryImpl(
            prometheusClient = prometheusApiClient,
            grafanaClient = grafanaAlertsClient,
            diunSource = diunLogAlertSource,
        )
    }

    override val cockpitLayoutManager: CockpitLayoutManager by lazy {
        CockpitLayoutManager(
            store = DataStoreCockpitLayoutStore(application),
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        )
    }

    // Plain client: no Termix cookie jar / auth interceptor, so Termix credentials never reach Spotify hosts.
    private val spotifyHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    override val spotifyClientConfig: SpotifyClientConfig by lazy {
        SpotifyClientConfig(buildClientId = BuildConfig.SPOTIFY_CLIENT_ID, store = cryptoStore)
    }

    override val spotifyAuthService: SpotifyAuthService by lazy {
        SpotifyAuthService(
            client = spotifyHttpClient,
            store = cryptoStore,
            config = spotifyClientConfig,
            scope = applicationScope,
        )
    }

    override val spotifyWebApi: SpotifyWebApi by lazy {
        SpotifyWebApi(client = spotifyHttpClient, tokens = spotifyAuthService)
    }

    override val localSpotifyPlayer: LocalSpotifyPlayer by lazy {
        LocalSpotifyPlayer(AndroidLocalSessionSource(application))
    }

    override val spotifyPreferencesStore: SpotifyPreferencesStore by lazy {
        DataStoreSpotifyPreferencesStore(application)
    }

    override val sponsorBlockClient: SponsorBlockClient by lazy {
        SponsorBlockClient(httpClient = spotifyHttpClient)
    }

    override val houseEnabled: Boolean = SiteConfig.HOUSE_URL.isNotBlank()

    private val bridgeHouseSourceLazy: Lazy<BridgeHouseSource> = lazy {
        BridgeHouseSource(
            baseUrl = SiteConfig.HOUSE_URL,
            client = okHttpClient,
            signedIn = authManager.sessionState.map { it.isAuthenticated }.distinctUntilChanged(),
            scope = applicationScope,
            onManualReconnect = {
                if (outpostReauthInterceptorLazy.isInitialized()) {
                    outpostReauthInterceptorLazy.value.clearBackoff(SiteConfig.HOUSE_URL.toHostOrSelf())
                }
            },
        )
    }

    override val houseSource: HouseSource?
        get() = if (houseEnabled) bridgeHouseSourceLazy.value else null
}
