package com.onyxlens.helix

import android.content.Intent
import android.graphics.Color.TRANSPARENT
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.core.content.IntentCompat
import com.onyxlens.helix.ui.cockpit.LocalEmbeddedMediaHost
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.xr.compose.platform.SpaceRequestResult
import androidx.xr.compose.platform.requestFullSpace
import androidx.xr.compose.platform.requestHomeSpace
import com.onyxlens.helix.core.spatial.UrxrUsbBulkSpec
import com.onyxlens.helix.core.spatial.WorkspaceDisplayBackend
import com.onyxlens.helix.di.AppContainer
import com.onyxlens.helix.di.endSignedInSession
import com.onyxlens.helix.di.houseViewModel
import com.onyxlens.helix.house.HouseViewModel
import com.onyxlens.helix.spatial.DisplayRefreshRatePolicy
import com.onyxlens.helix.spatial.ExternalDisplayWatcher
import com.onyxlens.helix.spatial.preferredWindowFrameRate
import com.onyxlens.helix.spotify.SpotifyViewModel
import com.onyxlens.helix.ui.cockpit.PlezyHostBridge
import com.onyxlens.helix.ui.spotify.LocalSpotifyViewModel
import com.onyxlens.helix.ui.dashboard.DashboardDestination
import com.onyxlens.helix.ui.dashboard.DashboardScreen
import com.onyxlens.helix.ui.house.LocalHouse
import com.onyxlens.helix.ui.house.LocalHouseEnabled
import com.onyxlens.helix.ui.layout.LocalCockpitLayoutManager
import com.onyxlens.helix.ui.panels.LocalNetworkLocation
import com.onyxlens.helix.ui.settings.ForgetAtSignOut
import com.onyxlens.helix.ui.settings.LocalWindowSettings
import com.onyxlens.helix.ui.settings.rememberSettingsState
import com.onyxlens.helix.ui.tailnet.LocalTailnetStatus
import kotlinx.coroutines.launch
import com.onyxlens.helix.ui.spatial.LocalUrxrCursorController
import com.onyxlens.helix.ui.spatial.LocalUrxrScreenshot
import com.onyxlens.helix.ui.spatial.UrxrCursorController
import com.onyxlens.helix.ui.spatial.UrxrPresentationHostEffect
import com.onyxlens.helix.ui.spatial.UrxrScreenshotController
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.DesktopViewModel
import com.onyxlens.helix.ui.state.MonitoringViewModel
import com.onyxlens.helix.ui.state.SpatialViewModel
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.TreeViewModel
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.tailnet.TailnetLoginPrompt
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import com.onyxlens.helix.ui.theme.HelixTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private lateinit var appContainer: AppContainer
    private lateinit var dashboardViewModel: DashboardViewModel
    private lateinit var monitoringViewModel: MonitoringViewModel
    private lateinit var terminalViewModel: TerminalViewModel
    private lateinit var workspaceViewModel: WorkspaceViewModel
    private lateinit var streamViewModel: StreamViewModel
    private lateinit var spatialViewModel: SpatialViewModel
    private lateinit var treeViewModel: TreeViewModel
    private lateinit var desktopViewModel: DesktopViewModel
    private lateinit var spotifyViewModel: SpotifyViewModel

    /** Null while nothing connects this app to a house. */
    private var houseViewModel: HouseViewModel? = null

    /** True while the URXR glasses / external presentation trackpad deck is in use. */
    private var urxrCursorController: UrxrCursorController? = null

    /** In-flight off-main display probe; see [detectDisplayBackend]. */
    private var displayDetectionJob: Job? = null

    /** Set when a probe is requested while one is already running, so the last request always wins. */
    @Volatile
    private var displayDetectionRerunRequested = false

    /** Non-null only when running on a URXR display whose Compose frame-rate hint should track the mode. */
    private var preferredComposeFrameRateHz by mutableStateOf<Float?>(null)

    private fun isTrackpadDeckActive(): Boolean {
        val s = spatialViewModel.uiState.value
        return s.isUrxrGlasses || s.urxrPresentationActive ||
            s.displayBackend is WorkspaceDisplayBackend.ExternalPresentation
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Helix is always dark, so the status bar icons are always light, also when the phone uses a light theme.
        enableEdgeToEdge(SystemBarStyle.dark(TRANSPARENT), SystemBarStyle.dark(TRANSPARENT))
        super.onCreate(savedInstanceState)

        val helixApp = application as HelixApp
        appContainer = helixApp.getOrCreateContainer { app ->
            AppContainer.create(app, intent)
        }

        // Attach Activity to ActivityProvider for CredentialManager Passkey assertions
        appContainer.activityProvider.attachActivity(this)
        // Start network monitoring on app launch so off-LAN tsnet starts immediately when configured.
        appContainer.refreshNetworkLocation()

        val dashboardFactory = DashboardViewModel.provideFactory(
            authManager = appContainer.authManager,
            repository = appContainer.homelabRepository,
            displayBackendDetector = appContainer.displayBackendDetector,
            monitoringRepository = appContainer.monitoringRepository,
            onSignOut = appContainer::endSignedInSession,
        )
        dashboardViewModel = ViewModelProvider(this, dashboardFactory)[DashboardViewModel::class.java]

        val monitoringFactory = MonitoringViewModel.provideFactory(appContainer.monitoringRepository)
        monitoringViewModel = ViewModelProvider(this, monitoringFactory)[MonitoringViewModel::class.java]

        val terminalFactory = TerminalViewModel.provideFactory(
            transport = appContainer.terminalTransport,
            workspaceRepo = appContainer.workspaceTreeRepository,
        )
        terminalViewModel = ViewModelProvider(this, terminalFactory)[TerminalViewModel::class.java]

        val workspaceFactory = WorkspaceViewModel.provideFactory(
            workspaceRepo = appContainer.workspaceTreeRepository,
        )
        workspaceViewModel = ViewModelProvider(this, workspaceFactory)[WorkspaceViewModel::class.java]

        val streamFactory = StreamViewModel.provideFactory(
            streamClient = appContainer.moonlightStreamClient,
            clipboardBridge = appContainer.clipboardBridge,
        )
        streamViewModel = ViewModelProvider(this, streamFactory)[StreamViewModel::class.java]

        val spatialFactory = SpatialViewModel.provideFactory(
            displayBackendDetector = appContainer.displayBackendDetector,
        )
        spatialViewModel = ViewModelProvider(this, spatialFactory)[SpatialViewModel::class.java]

        val treeFactory = TreeViewModel.provideFactory(
            workspaceRepo = appContainer.workspaceTreeRepository,
        )
        treeViewModel = ViewModelProvider(this, treeFactory)[TreeViewModel::class.java]

        val desktopFactory = DesktopViewModel.provideFactory(
            api = appContainer.selkiesApi,
            proxyFactory = appContainer.desktopProxyFactory,
            authManager = appContainer.authManager,
        )
        desktopViewModel = ViewModelProvider(this, desktopFactory)[DesktopViewModel::class.java]

        val spotifyFactory = SpotifyViewModel.provideFactory(
            auth = appContainer.spotifyAuthService,
            api = appContainer.spotifyWebApi,
            localPlayer = appContainer.localSpotifyPlayer,
            config = appContainer.spotifyClientConfig,
            prefsStore = appContainer.spotifyPreferencesStore,
        )
        spotifyViewModel = ViewModelProvider(this, spotifyFactory)[SpotifyViewModel::class.java]

        houseViewModel = appContainer.houseViewModel(this)

        // OLED keep-screen-on only while the Pixel Trackpad Deck / external presentation is active
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                spatialViewModel.uiState.collect { state ->
                    if (isTrackpadDeckActive()) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                    preferredComposeFrameRateHz = DisplayRefreshRatePolicy.applyWindowRefreshRate(
                        activity = this@MainActivity,
                        backend = state.displayBackend,
                    )
                }
            }
        }

        handleOidcIntent(intent)

        // Off the main thread: the probe is binder IPC to UsbManager/DisplayManager and used to stall the frame
        // on cold start and on every USB attach.
        detectDisplayBackend()
        lifecycle.addObserver(ExternalDisplayWatcher(this, ::detectDisplayBackend))
        handleUrxrAttachIntent(intent)

        val initialPanelId = intent?.getStringExtra("helix_panel_id")
        val initialDestination = when (initialPanelId) {
            "terminal" -> DashboardDestination.TERMINAL
            "workspace" -> DashboardDestination.WORKSPACE
            else -> DashboardDestination.HOSTS
        }

        setContent {
            HelixTheme {
                TailnetLoginPrompt(appContainer.tailnetStatus, appContainer.moonlightStreamClient.state)
                val isAndroidXr by spatialViewModel.uiState.collectSliceWithLifecycle {
                    it.isAndroidXr
                }

                val mediaChooserHost = remember {
                    com.onyxlens.helix.ui.cockpit.MediaChooserHost(
                        plezy = com.onyxlens.helix.ui.cockpit.PlezyMediaHost(
                            activity = this@MainActivity,
                            lifecycle = lifecycle,
                            onVideoStarted = spotifyViewModel::pauseIfPlaying,
                        ),
                        youtube = com.onyxlens.helix.ui.cockpit.YouTubeWebViewHost(
                            lifecycle = lifecycle,
                            sponsorBlockClient = appContainer.sponsorBlockClient,
                            onVideoStarted = spotifyViewModel::pauseIfPlaying,
                        ),
                    )
                }
                // Play on Spotify pauses the video in Helix.
                DisposableEffect(mediaChooserHost) {
                    spotifyViewModel.video = mediaChooserHost
                    onDispose { spotifyViewModel.video = null }
                }
                val cursorController = remember {
                    UrxrCursorController(
                        onStreamInput = streamViewModel::sendInput,
                        onTerminalInput = terminalViewModel::sendInput,
                        onTerminalSpecialKey = terminalViewModel::sendSpecialKey,
                        onBoundaryCrossHaptic = {
                            window.decorView.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                        },
                    ).also { urxrCursorController = it }
                }
                val isAuthenticated by dashboardViewModel.uiState.collectSliceWithLifecycle {
                    it.authState.isAuthenticated
                }
                val windowSettings = rememberSettingsState()
                ForgetAtSignOut(windowSettings, isAuthenticated)
                val screenshotController = remember { UrxrScreenshotController(applicationContext, lifecycleScope) }

                CompositionLocalProvider(
                    LocalCockpitLayoutManager provides appContainer.cockpitLayoutManager,
                    LocalNetworkLocation provides appContainer.networkLocation,
                    LocalTailnetStatus provides appContainer.tailnetStatus,
                    LocalHouseEnabled provides appContainer.houseEnabled,
                    LocalHouse provides houseViewModel,
                    LocalSpotifyViewModel provides spotifyViewModel,
                    LocalEmbeddedMediaHost provides mediaChooserHost,
                    LocalUrxrCursorController provides cursorController,
                    LocalUrxrScreenshot provides screenshotController,
                    // Above the phone and the glasses, which share them.
                    LocalWindowSettings provides windowSettings,
                ) {
                    // `enabled` deliberately ignores auth: the glasses window and its ViewTree owners stay attached
                    // through sign-in changes, which is the crash fix. What the glasses may *show* is gated inside the
                    // presentation composition (urxrPresentationContent): cockpit only when signed in, otherwise a
                    // panel saying to sign in on the phone.
                    UrxrPresentationHostEffect(
                        presentationManager = appContainer.urxrPresentationManager,
                        enabled = !isAndroidXr,
                        authSession = appContainer.authManager.sessionState,
                        streamViewModel = streamViewModel,
                        streamUiState = streamViewModel.uiState,
                        terminalViewModel = terminalViewModel,
                        terminalUiState = terminalViewModel.uiState,
                        workspaceViewModel = workspaceViewModel,
                        workspaceUiState = workspaceViewModel.uiState,
                        dashboardViewModel = dashboardViewModel,
                        monitoringViewModel = monitoringViewModel,
                        spatialViewModel = spatialViewModel,
                        cursorController = cursorController,
                        mediaChooserHost = mediaChooserHost,
                        spotifyViewModel = spotifyViewModel,
                        desktopViewModel = desktopViewModel,
                    )
                    Box(Modifier.preferredWindowFrameRate(preferredComposeFrameRateHz).fillMaxSize()) {
                        DashboardScreen(
                            viewModel = dashboardViewModel,
                            terminalViewModel = terminalViewModel,
                            workspaceViewModel = workspaceViewModel,
                            streamViewModel = streamViewModel,
                            spatialViewModel = spatialViewModel,
                            monitoringViewModel = monitoringViewModel,
                            treeViewModel = treeViewModel,
                            desktopViewModel = desktopViewModel,
                            initialDestination = initialDestination,
                            initialPanelId = initialPanelId,
                            onDetachWindow = { panelId -> launchDetachedPanelWindow(panelId) },
                            onRequestFullSpace = {
                                lifecycleScope.launch {
                                    runCatching { requestFullSpace() }
                                        .onSuccess { res ->
                                            if (res is SpaceRequestResult.Success) {
                                                spatialViewModel.setFullSpace()
                                            }
                                        }
                                }
                            },
                            onRequestHomeSpace = {
                                lifecycleScope.launch {
                                    runCatching { requestHomeSpace() }
                                        .onSuccess { res ->
                                            if (res is SpaceRequestResult.Success) {
                                                spatialViewModel.setHomeSpace()
                                            }
                                        }
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOidcIntent(intent)
        handleUrxrAttachIntent(intent)
        PlezyHostBridge.onNewIntent(intent)
    }

    @Deprecated("Forwarded to the embedded Plezy engine")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        PlezyHostBridge.onActivityResult(requestCode, resultCode, data)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        PlezyHostBridge.onRequestPermissionsResult(requestCode, permissions, grantResults)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        PlezyHostBridge.onUserLeaveHint()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        PlezyHostBridge.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        appContainer.activityProvider.attachActivity(this)
        preferredComposeFrameRateHz = DisplayRefreshRatePolicy.applyWindowRefreshRate(
            activity = this,
            backend = spatialViewModel.uiState.value.displayBackend,
        )
        detectDisplayBackend()
        appContainer.refreshNetworkLocation()
        // Back in the foreground (often the next day): renew the Authentik outpost cookies if they are older than
        // the refresh interval, so the first Termix call does not have to bounce. With implicit-consent authorization
        // on the proxy providers (docs/server-setup.md) this needs no passkey prompt.
        if (appContainer.authManager.sessionState.value.isAuthenticated) {
            lifecycleScope.launch { appContainer.authManager.refreshOutpostCookies(force = false) }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        appContainer.activityProvider.detachActivity(this)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN && isTrackpadDeckActive()) {
            // Track the press so onKeyLongPress fires once; the system volume stays untouched on the deck.
            if (event?.repeatCount == 0) event.startTracking()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyLongPress(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN && isTrackpadDeckActive()) {
            // Long press volume down triggers 3DoF recenter (once per press)
            spatialViewModel.recenter3Dof()
            urxrCursorController?.recenter()
            return true
        }
        return super.onKeyLongPress(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN && isTrackpadDeckActive()) return true
        return super.onKeyUp(keyCode, event)
    }

    private fun handleOidcIntent(intent: Intent?) {
        val data = intent?.data ?: return
        // Termix OIDC callback intent filter: scheme="termix-mobile", host="oidc-callback"
        if (data.scheme == "termix-mobile" && data.host == "oidc-callback") {
            dashboardViewModel.onOidcCallbackUri(data.toString())
        }
    }

    private fun launchDetachedPanelWindow(panelId: String) {
        DetachedPanelActivity.launch(this, panelId)
    }

    /**
     * Handles the singleTop intent the system delivers for an attached USB device that matches
     * res/xml/usb_device_filter.xml. The filter already limits which devices reach us; this is the second
     * guard so only URXR glasses (`UrxrUsbBulkSpec`) trigger a re-probe of the display backend.
     */
    private fun handleUrxrAttachIntent(intent: Intent?) {
        if (intent?.action != UsbManager.ACTION_USB_DEVICE_ATTACHED) return
        val device = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            ?: return
        if (UrxrUsbBulkSpec.matchesDevice(device.vendorId, device.productId)) {
            detectDisplayBackend()
        }
    }

    /**
     * Runs the display / URXR probe off the main thread, single flight with re-run. Attach intents and onResume
     * arrive together, and every probe is binder IPC into UsbManager and DisplayManager; running it inline on the
     * main thread is what stalled the app on cold start and on relaunch.
     *
     * A request that arrives mid-probe is not dropped: an attach intent handled here can beat the enumeration the
     * in-flight probe already did, so the loop probes once more and the latest request wins.
     */
    private fun detectDisplayBackend() {
        if (displayDetectionJob?.isActive == true) {
            displayDetectionRerunRequested = true
            return
        }
        // The loop runs on Main and only the probe hops to IO. The re-run flag and isActive are then read and
        // written on the same thread, so a request can not slip in between the last flag read and the job ending.
        displayDetectionJob = lifecycleScope.launch {
            do {
                displayDetectionRerunRequested = false
                withContext(Dispatchers.IO) {
                    dashboardViewModel.detectDisplayBackend()
                    spatialViewModel.detectDisplayBackend()
                }
            } while (displayDetectionRerunRequested)
        }
    }
}
