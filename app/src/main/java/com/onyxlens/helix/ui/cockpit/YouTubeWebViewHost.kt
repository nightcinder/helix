package com.onyxlens.helix.ui.cockpit

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.onyxlens.helix.media.youtube.SponsorBlockClient
import com.onyxlens.helix.media.youtube.VideoUrlTransition
import com.onyxlens.helix.media.youtube.YouTubeVideoLoadTracker
import com.onyxlens.helix.media.youtube.buildApplySegmentsJs
import com.onyxlens.helix.media.youtube.buildSponsorBlockBootstrapJs
import com.onyxlens.helix.media.youtube.isAllowedYouTubeUrl
import com.onyxlens.helix.media.youtube.stripWebViewUaToken
import com.onyxlens.helix.ui.theme.HelixFilterChip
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
 * A single `WebView` instance is reused across compact slot and expanded center placements so playback continues
 * smoothly without reloading, and is tied to [lifecycle] (`ON_STOP` pauses, `ON_START` resumes, `ON_DESTROY` destroys).
 */
@Stable
class YouTubeWebViewHost(
    private val lifecycle: Lifecycle,
    private val sponsorBlockClient: SponsorBlockClient,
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
    private var videoActive by mutableStateOf(false)
    private var sponsorBlockEnabled by mutableStateOf(true)
    private var canGoBack by mutableStateOf(false)

    private val lifecycleObserver = LifecycleEventObserver { _, event ->
        when (event) {
            Lifecycle.Event.ON_STOP -> pausePlayback()
            // pausePlayback() ends in WebView.onPause(); resume it when the app returns to the foreground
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
    override fun hasVideo(): Boolean = videoActive

    /** Pauses active `<video>` playback when the user navigates back to the chooser or the Activity stops. */
    fun pausePlayback() {
        videoActive = false
        mainHandler.post {
            webView?.evaluateJavascript(
                "document.querySelectorAll('video').forEach(function(v){if(!v.paused)v.pause();});",
                null,
            )
            webView?.onPause()
            CookieManager.getInstance().flush()
        }
    }

    /** Releases the underlying `WebView` and cancels pending SponsorBlock fetches when the Activity is destroyed. */
    fun destroy() {
        if (destroyed) return
        destroyed = true
        lifecycle.removeObserver(lifecycleObserver)
        scope.cancel()
        releaseWebView()
    }

    /**
     * Drops the current `WebView` without disabling the host, so [Content] can build a new one when the display
     * density changes (the phone cockpit and the glasses `Presentation` are different displays).
     */
    private fun releaseWebView() {
        fetchJob?.cancel()
        fetchJob = null
        videoActive = false
        canGoBack = false
        webViewDensityDpi = 0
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
        Column(modifier = modifier.fillMaxSize()) {
            if (!state.hasVideo) {
                YouTubeControlsBar(
                    canGoBack = canGoBack,
                    sponsorBlockEnabled = sponsorBlockEnabled,
                    onBack = { webView?.takeIf { it.canGoBack() }?.goBack() },
                    onReload = { webView?.reload() },
                    onToggleSponsorBlock = {
                        val next = !sponsorBlockEnabled
                        sponsorBlockEnabled = next
                        mainHandler.post {
                            webView?.evaluateJavascript("window.__helixSbEnabled=$next;", null)
                        }
                    },
                )
            }
            AndroidView(
                factory = {
                    val wv = getOrCreateWebView(viewContext)
                    (wv.parent as? ViewGroup)?.removeView(wv)
                    wv
                },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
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
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    return !isAllowedYouTubeUrl(request?.url?.toString())
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if (destroyed) return
                    canGoBack = view?.canGoBack() == true
                    // New page loads create a fresh JS context: reset video tracking, re-install bootstrap + toggle.
                    videoLoadTracker.onPageFinished()
                    view?.evaluateJavascript(buildSponsorBlockBootstrapJs(), null)
                    view?.evaluateJavascript("window.__helixSbEnabled=$sponsorBlockEnabled;", null)
                    handleUrlChange(url)
                    CookieManager.getInstance().flush()
                }
            }
            loadUrl(YOUTUBE_HOME_URL)
        }
        webView = wv
        webViewDensityDpi = densityDpi
        return wv
    }

    private fun handleUrlChange(url: String?) {
        if (destroyed) return
        canGoBack = webView?.canGoBack() == true
        when (val transition = videoLoadTracker.onUrlChanged(url)) {
            VideoUrlTransition.NoVideo -> {
                fetchJob?.cancel()
                videoActive = false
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
            mainHandler.post { if (!destroyed) videoActive = isPlaying }
        }
    }

    companion object {
        private const val YOUTUBE_HOME_URL = "https://www.youtube.com"
        private const val JS_BRIDGE_NAME = "HelixYouTube"
    }
}

@Composable
private fun YouTubeControlsBar(
    canGoBack: Boolean,
    sponsorBlockEnabled: Boolean,
    onBack: () -> Unit,
    onReload: () -> Unit,
    onToggleSponsorBlock: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = DockTouchTarget)
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        IconButton(
            onClick = onBack,
            enabled = canGoBack,
            modifier = Modifier.defaultMinSize(minWidth = DockTouchTarget, minHeight = DockTouchTarget),
        ) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "YouTube back")
        }
        IconButton(
            onClick = onReload,
            modifier = Modifier.defaultMinSize(minWidth = DockTouchTarget, minHeight = DockTouchTarget),
        ) {
            Icon(Icons.Default.Refresh, contentDescription = "Reload YouTube")
        }
        HelixFilterChip(
            selected = sponsorBlockEnabled,
            onClick = onToggleSponsorBlock,
            label = { Text("SponsorBlock", fontSize = 14.sp) },
        )
    }
}
