package com.onyxlens.helix.ui.cockpit

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.net.http.SslError
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.onyxlens.helix.R
import com.onyxlens.helix.media.youtube.PAUSE_VIDEOS_JS
import com.onyxlens.helix.media.youtube.RESUME_VIDEO_JS
import com.onyxlens.helix.media.youtube.SponsorBlockClient
import com.onyxlens.helix.media.youtube.VideoUrlTransition
import com.onyxlens.helix.media.youtube.YouTubeVideoLoadTracker
import com.onyxlens.helix.media.youtube.buildApplySegmentsJs
import com.onyxlens.helix.media.youtube.buildSponsorBlockBootstrapJs
import com.onyxlens.helix.media.youtube.isAllowedYouTubeUrl
import com.onyxlens.helix.media.youtube.stripWebViewUaToken
import com.onyxlens.helix.ui.theme.HelixFilterChip
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import com.onyxlens.helix.ui.workspace.RowButton
import com.onyxlens.helix.ui.workspace.RowIcon
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Embeds authenticated `youtube.com` inside a hardened Android `WebView` with persistent cookies (for YouTube
 * Premium + user's Home/Subscriptions/History/Watch Later) and client-side SponsorBlock segment skipping.
 *
 * A single `WebView` instance is reused across compact slot and expanded center placements so the page is not loaded
 * again, and is tied to [lifecycle] (`ON_STOP` pauses, `ON_START` resumes, `ON_DESTROY` destroys). A video that played
 * before the view moved plays on after it ([YouTubePlayback]).
 */
@Suppress("TooManyFunctions") // One WebView host with its platform callbacks and load watchdog.
@Stable
class YouTubeWebViewHost(
    private val lifecycle: Lifecycle,
    private val sponsorBlockClient: SponsorBlockClient,
    onVideoStarted: () -> Unit = {},
) : EmbeddedMediaHost {
    override val id: String = "youtube"
    override val providesOwnVideoSurface: Boolean = true

    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val videoLoadTracker = YouTubeVideoLoadTracker()

    private var webView: WebView? = null
    private var webViewDensityDpi: Int = 0
    private var fetchJob: Job? = null
    private var destroyed = false
    private val playback = YouTubePlayback(onVideoStarted)
    private var sponsorBlockEnabled by mutableStateOf(true)

    /** YouTube's own history has a page before this one. */
    private var canGoBack by mutableStateOf(false)

    /** Why the page failed to load; null while it is loading or fine. Reload tries again. */
    private var failureReason by mutableStateOf<String?>(null)
    private val failed: Boolean get() = failureReason != null

    /** True until the first page finishes, so a slow load shows a state instead of a blank panel. */
    private var loading by mutableStateOf(true)
    private var hasLoadedOnce by mutableStateOf(false)
    private var watchdog: Runnable? = null

    private val lifecycleObserver = LifecycleEventObserver { _, event ->
        when (event) {
            Lifecycle.Event.ON_STOP -> pauseVideo()
            // pauseVideo() ends in WebView.onPause(); resume it when the app returns to the foreground
            // (Home, headset sleep, app switch), because Content stays composed while stopped.
            Lifecycle.Event.ON_START -> mainHandler.post { if (!destroyed) webView?.onResume() }
            Lifecycle.Event.ON_DESTROY -> destroy()
            else -> Unit
        }
    }

    init {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            lifecycle.addObserver(lifecycleObserver)
        } else {
            mainHandler.post { if (!destroyed) lifecycle.addObserver(lifecycleObserver) }
        }
    }

    @Composable
    override fun isAvailable(): Boolean = true

    @Composable
    override fun hasVideo(): Boolean = playback.playing

    /** Pauses the video and the view: the page is left, it leaves the screen or the Activity stops. */
    override fun pauseVideo() {
        yieldSound()
        mainHandler.post {
            webView?.onPause()
            CookieManager.getInstance().flush()
        }
    }

    /** Spotify starts: only the video stops, the page stays in use. */
    override fun yieldSound() {
        playback.stopped()
        mainHandler.post { webView?.evaluateJavascript(PAUSE_VIDEOS_JS, null) }
    }

    @Composable
    override fun BarActions() {
        if (canGoBack) RowButton(stringResource(R.string.media_previous_page), of = null) { webView?.goBack() }
        HelixFilterChip(
            selected = sponsorBlockEnabled,
            onClick = {
                val next = !sponsorBlockEnabled
                sponsorBlockEnabled = next
                webView?.evaluateJavascript("window.__helixSbEnabled=$next;", null)
            },
            label = {
                Text(stringResource(R.string.media_skip_sponsors), style = MaterialTheme.typography.labelLarge)
            },
            modifier = Modifier.heightIn(min = DockTouchTarget),
        )
        RowIcon(HelixIcons.Refresh, stringResource(R.string.media_reload_youtube)) {
            if (failed) reloadAfterFailure() else webView?.reload()
        }
    }

    /** Clears the failure message, then reloads a live view or lets [Content] build a new one for a dead renderer. */
    private fun reloadAfterFailure() {
        failureReason = null
        hasLoadedOnce = false
        loading = true
        val live = webView
        if (live != null) {
            beginLoad()
            live.reload()
        } else {
            cancelWatchdog()
        }
    }

    /** Starts one load: the watchdog turns a silent/slow load into a visible failure with a Retry. */
    private fun beginLoad() {
        loading = true
        scheduleWatchdog()
    }

    private fun scheduleWatchdog() {
        cancelWatchdog()
        val task = Runnable {
            if (!destroyed && loading && failureReason == null) markFailed(LOAD_TIMEOUT_REASON)
        }
        watchdog = task
        mainHandler.postDelayed(task, LOAD_TIMEOUT_MS)
    }

    private fun cancelWatchdog() {
        watchdog?.let { mainHandler.removeCallbacks(it) }
        watchdog = null
    }

    /** Releases the underlying `WebView` and cancels pending SponsorBlock fetches when the Activity is destroyed. */
    fun destroy() {
        if (destroyed) return
        destroyed = true
        cancelWatchdog()
        lifecycle.removeObserver(lifecycleObserver)
        scope.cancel()
        releaseWebView()
    }

    /**
     * Drops the current `WebView` without disabling the host, so [Content] can build a new one when the display
     * density changes (the phone cockpit and the glasses `Presentation` are different displays).
     */
    private fun releaseWebView() {
        cancelWatchdog()
        fetchJob?.cancel()
        fetchJob = null
        playback.stopped()
        canGoBack = false
        webViewDensityDpi = 0
        hasLoadedOnce = false
        val wv = webView ?: return
        webView = null
        mainHandler.post {
            CookieManager.getInstance().flush()
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.stopLoading()
            wv.onPause()
            wv.removeJavascriptInterface(JS_BRIDGE_NAME)
            wv.destroy()
        }
    }

    @Composable
    override fun Content(state: EmbeddedMediaState, modifier: Modifier) {
        val viewContext = LocalContext.current
        DisposableEffect(Unit) {
            mainHandler.post { if (!destroyed) webView?.onResume() }
            onDispose { CookieManager.getInstance().flush() }
        }
        val reason = failureReason
        if (reason != null) {
            Box(modifier = modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        stringResource(R.string.media_youtube_stopped),
                        style = MaterialTheme.typography.bodyLarge,
                        color = HelixTextSecondary,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        reason,
                        style = MaterialTheme.typography.bodyMedium,
                        color = HelixTextSecondary,
                        textAlign = TextAlign.Center,
                    )
                    RowButton(stringResource(R.string.media_reload_youtube), of = null, onClick = ::reloadAfterFailure)
                }
            }
            return
        }
        // The Back key goes through the pages of YouTube first. The arrow in the bar leaves at once.
        BackHandler(enabled = canGoBack) { webView?.goBack() }
        Box(modifier = modifier.fillMaxSize()) {
            AndroidView(
                factory = {
                    val wv = getOrCreateWebView(viewContext)
                    (wv.parent as? ViewGroup)?.removeView(wv)
                    wv
                },
                modifier = Modifier.fillMaxSize(),
            )
            if (loading && !hasLoadedOnce) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(R.string.media_youtube_loading),
                        style = MaterialTheme.typography.bodyLarge,
                        color = HelixTextSecondary,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun getOrCreateWebView(viewContext: Context): WebView {
        val densityDpi = viewContext.resources.displayMetrics.densityDpi
        webView?.let { existing ->
            if (webViewDensityDpi == densityDpi) return existing
            // The WebView derives CSS pixels from its context's density. The phone cockpit and the glasses
            // Presentation are separate displays, so a view built for one must not be reused on the other.
            releaseWebView()
        }
        val wv = WebView(viewContext).apply {
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                mediaPlaybackRequiresUserGesture = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                // Honour YouTube's <meta name="viewport"> and fit the page to the window. Without these the
                // WebView lays the page out at its default desktop-width viewport and does not zoom it to the
                // window, so the mobile site opens massively magnified with only a slice visible.
                useWideViewPort = true
                loadWithOverviewMode = true
                userAgentString = stripWebViewUaToken(userAgentString)
            }
            CookieManager.getInstance().let { cm ->
                cm.setAcceptCookie(true)
                cm.setAcceptThirdPartyCookies(this, true)
            }
            addJavascriptInterface(YouTubeJsBridge(), JS_BRIDGE_NAME)
            webViewClient = Client()
            addOnAttachStateChangeListener(Moves())
            beginLoad()
            loadUrl(YOUTUBE_HOME_URL)
        }
        webView = wv
        webViewDensityDpi = densityDpi
        return wv
    }

    private fun handleUrlChange(url: String?) {
        if (destroyed) return
        when (val transition = videoLoadTracker.onUrlChanged(url)) {
            VideoUrlTransition.NoVideo -> {
                fetchJob?.cancel()
                // The page reports the video itself when it goes. A move must not end here.
            }
            VideoUrlTransition.SameVideo -> Unit
            is VideoUrlTransition.NewVideo -> {
                val videoId = transition.videoId
                fetchJob?.cancel()
                fetchJob = scope.launch {
                    val segments = sponsorBlockClient.fetchSegments(videoId).getOrDefault(emptyList())
                    if (!destroyed && videoLoadTracker.activeVideoId == videoId) {
                        val js = buildApplySegmentsJs(videoId, segments, enabled = sponsorBlockEnabled)
                        webView?.evaluateJavascript(js, null)
                    }
                }
            }
        }
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean =
            !isAllowedYouTubeUrl(request?.url?.toString())

        override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
            canGoBack = view?.canGoBack() == true
        }

        // A new page has no video until it says so.
        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            playback.stopped()
            if (failureReason == null) beginLoad()
        }

        override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
            if (request?.isForMainFrame == true) {
                markFailed(error?.description?.toString()?.takeIf { it.isNotBlank() } ?: "Could not load YouTube.")
            }
        }

        override fun onReceivedHttpError(
            view: WebView?,
            request: WebResourceRequest?,
            errorResponse: WebResourceResponse?,
        ) {
            if (request?.isForMainFrame == true && (errorResponse?.statusCode ?: 0) >= HTTP_ERROR_MIN) {
                markFailed("YouTube answered HTTP ${errorResponse?.statusCode}.")
            }
        }

        override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
            // Never proceed past a bad certificate; show the failure so the panel is not left blank.
            handler?.cancel()
            markFailed("The secure connection to YouTube was refused.")
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            super.onPageFinished(view, url)
            if (destroyed || failed) return
            cancelWatchdog()
            loading = false
            hasLoadedOnce = true
            // New page loads create a fresh JS context: reset video tracking, re-install bootstrap + toggle.
            videoLoadTracker.onPageFinished()
            view?.evaluateJavascript(buildSponsorBlockBootstrapJs(), null)
            view?.evaluateJavascript("window.__helixSbEnabled=$sponsorBlockEnabled;", null)
            handleUrlChange(url)
            CookieManager.getInstance().flush()
        }

        override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
            view?.let(::discard)
            return true
        }

        /** The renderer of [view] is gone, which ends the app unless the view is given up. */
        private fun discard(view: WebView) {
            val current = view === webView
            if (current) webView = null
            (view.parent as? ViewGroup)?.removeView(view)
            view.destroy()
            if (!current) return
            markFailed("The YouTube page stopped.")
        }
    }

    /** A main-frame load failed; show the reason and Reload instead of a blank panel. */
    private fun markFailed(reason: String) {
        if (destroyed) return
        cancelWatchdog()
        webView?.stopLoading()
        fetchJob?.cancel()
        fetchJob = null
        playback.stopped()
        canGoBack = false
        loading = false
        hasLoadedOnce = false
        failureReason = reason
    }

    /** The view moves between places by leaving the window and joining it again. */
    private inner class Moves : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) {
            if (playback.isMoving) (view as WebView).evaluateJavascript(RESUME_VIDEO_JS, null)
        }

        override fun onViewDetachedFromWindow(view: View) = playback.viewLeftWindow()
    }

    private inner class YouTubeJsBridge {
        @JavascriptInterface
        fun onVideoChanged(url: String?) {
            // Input sanity check only, not caller authentication: addJavascriptInterface exposes this bridge to
            // every frame (ad and embed iframes included), and a caller can pass any allowed URL. The effects
            // are bounded: a SponsorBlock lookup for a normalised video ID, and the active-video flag.
            if (!isAllowedYouTubeUrl(url)) return
            mainHandler.post { handleUrlChange(url) }
        }

        @JavascriptInterface
        fun onPlaybackStateChanged(isPlaying: Boolean) {
            mainHandler.post { if (!destroyed) playback.reported(isPlaying) }
        }

        @JavascriptInterface
        fun onResumed(isPlaying: Boolean) {
            mainHandler.post { if (!destroyed) playback.resumed(isPlaying) }
        }
    }

    companion object {
        private const val YOUTUBE_HOME_URL = "https://www.youtube.com"
        private const val JS_BRIDGE_NAME = "HelixYouTube"
        private const val HTTP_ERROR_MIN = 400
        private const val LOAD_TIMEOUT_MS = 20_000L
        private const val LOAD_TIMEOUT_REASON = "YouTube did not load in time."
    }
}
