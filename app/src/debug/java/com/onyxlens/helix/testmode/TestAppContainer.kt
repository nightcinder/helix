package com.onyxlens.helix.testmode

import android.app.Application
import com.onyxlens.helix.api.DockerApiClient
import com.onyxlens.helix.api.HomelabRepositoryImpl
import com.onyxlens.helix.api.SftpApiClient
import com.onyxlens.helix.api.TermixApiClient
import com.onyxlens.helix.api.WorkspaceTreeRepositoryImpl
import com.onyxlens.helix.core.api.DockerApi
import com.onyxlens.helix.core.api.HomelabRepository
import com.onyxlens.helix.core.api.SftpApi
import com.onyxlens.helix.core.api.TermixApi
import com.onyxlens.helix.core.api.WorkspaceTreeRepository
import com.onyxlens.helix.core.auth.AuthManager
import com.onyxlens.helix.core.auth.TokenProvider
import com.onyxlens.helix.core.monitoring.MonitoringRepository
import com.onyxlens.helix.core.spatial.AndroidDisplayEnvironmentProbe
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.core.stream.MoonlightStreamClient
import com.onyxlens.helix.core.terminal.TerminalTransport
import com.onyxlens.helix.di.AppContainer
import com.onyxlens.helix.house.HouseSource
import com.onyxlens.helix.spatial.UrxrPresentationManager
import com.onyxlens.helix.spotify.LocalSpotifyPlayer
import com.onyxlens.helix.spotify.SpotifyAuthService
import com.onyxlens.helix.spotify.SpotifyClientConfig
import com.onyxlens.helix.spotify.SpotifyWebApi
import com.onyxlens.helix.ui.panels.NetworkLocation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * [AppContainer] for test mode: the real repositories and API clients run on top of canned Termix replies and a
 * fake terminal, streams run without a PC, auth is a pre-signed-in fake, monitoring is a fixed snapshot, and Spotify
 * is a sample account with a silent player. Everything else (layout, YouTube, Plezy) comes from [base] and makes no
 * call until the user starts it.
 */
class TestAppContainer(
    private val base: AppContainer,
    private val application: Application,
    displayName: String?,
) : AppContainer by base {

    private val fakeAuth by lazy { FakeAuthManager() }

    override val authManager: AuthManager get() = fakeAuth
    override val tokenProvider: TokenProvider get() = fakeAuth

    private val termixClient by lazy { FakeTermixServer.client(FakeTermixServer()) }

    override val termixApi: TermixApi by lazy { FakeTermixApi(TermixApiClient(termixClient, FakeTermixServer.BASE_URL)) }
    override val dockerApi: DockerApi by lazy { DockerApiClient(termixClient, FakeTermixServer.BASE_URL) }
    override val sftpApi: SftpApi by lazy { SftpApiClient(termixClient, FakeTermixServer.BASE_URL) }

    override val homelabRepository: HomelabRepository by lazy { HomelabRepositoryImpl(api = termixApi) }
    override val workspaceTreeRepository: WorkspaceTreeRepository by lazy {
        WorkspaceTreeRepositoryImpl(dockerApi = dockerApi, sftpApi = sftpApi)
    }
    override val terminalTransport: TerminalTransport by lazy { FakeTerminalTransport() }
    override val moonlightStreamClient: MoonlightStreamClient by lazy { FakeStreamClient() }
    override val monitoringRepository: MonitoringRepository by lazy { FakeMonitoringRepository() }

    private val spotifyApp by lazy { SampleSpotifyApp() }
    private val spotifyClient by lazy { SampleSpotifyServer.client(SampleSpotifyServer(spotifyApp)) }
    private val spotifyStore by lazy { SampleSpotifyServer.signedInStore() }

    override val spotifyClientConfig: SpotifyClientConfig by lazy {
        SpotifyClientConfig(buildClientId = "testmode", store = spotifyStore)
    }
    override val spotifyAuthService: SpotifyAuthService by lazy {
        SpotifyAuthService(
            client = spotifyClient,
            store = spotifyStore,
            config = spotifyClientConfig,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            accountsBaseUrl = "https://accounts.example.com",
        )
    }
    override val spotifyWebApi: SpotifyWebApi by lazy { SpotifyWebApi(spotifyClient, spotifyAuthService) }
    override val localSpotifyPlayer: LocalSpotifyPlayer by lazy { LocalSpotifyPlayer(spotifyApp) }

    override val displayBackendDetector: DisplayBackendDetector by lazy {
        val real = AndroidDisplayEnvironmentProbe(application)
        DisplayBackendDetector(if (displayName != null) NamedDisplayProbe(real, displayName) else real)
    }

    override val urxrPresentationManager: UrxrPresentationManager by lazy {
        UrxrPresentationManager(context = application, backendDetector = displayBackendDetector)
    }

    override val networkLocation: StateFlow<NetworkLocation> =
        MutableStateFlow(NetworkLocation.LAN).asStateFlow()

    override fun refreshNetworkLocation() = Unit

    override val houseSource: HouseSource by lazy {
        SampleHouse(CoroutineScope(SupervisorJob() + Dispatchers.Default))
    }

    override val houseEnabled: Boolean = true
}
