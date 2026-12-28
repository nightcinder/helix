@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.desktop

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.onyxlens.helix.ui.theme.HelixPanel
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicBoolean

private class WebViewHolder(
    val webView: WebView,
    val destroyed: AtomicBoolean,
)

private fun forbiddenResource(): WebResourceResponse = WebResourceResponse(
    "text/plain",
    "utf-8",
    HTTP_FORBIDDEN,
    "Forbidden",
    emptyMap(),
    ByteArrayInputStream(ByteArray(0)),
)

/**
 * The only network surface of the desktop viewer: a locked-down WebView with no JavaScript bridge that loads
 * only the loopback proxy page of this one Selkies session. Everything outside that origin is refused here and
 * by `shouldOverrideUrlLoading`; file/content access, mixed content, popups and downloads are off.
 */
@SuppressLint("SetJavaScriptEnabled")
private fun createDesktopWebView(
    context: Context,
    pageUrl: String,
    token: String,
    origin: DesktopPageOrigin,
    onRendererGone: () -> Unit,
    onPageFailed: () -> Unit,
    onLoaded: () -> Unit,
    holderBox: Array<WebViewHolder?>,
): WebViewHolder {
    val destroyed = AtomicBoolean(false)
    val wv = WebView(context).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        setBackgroundColor(Color.BLACK)
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION")
            databaseEnabled = false
            setGeolocationEnabled(false)
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = WebSettings.LOAD_NO_CACHE
        }
        setDownloadListener { _, _, _, _, _ -> }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                // Stay inside this one session page; any other navigation is dropped here.
                val allowed = isAllowedSessionUrl(request?.url, origin, token)
                return !allowed
            }

            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val uri = request?.url
                val inline = uri?.scheme?.lowercase() == "blob" || uri?.scheme?.lowercase() == "data"
                return if (inline || isAllowedSessionUrl(uri, origin, token)) null else forbiddenResource()
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: android.webkit.WebResourceError?,
            ) {
                if (request?.isForMainFrame == true) onPageFailed()
            }
            // HTTP errors on the main page are reported by the loopback proxy with their specific cause
            // (signed out, session ended or unreachable); do not overwrite that with a generic page failure.

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                onLoaded()
            }

            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                if (destroyed.compareAndSet(false, true)) {
                    (view?.parent as? ViewGroup)?.removeView(view)
                    runCatching {
                        view?.stopLoading()
                        view?.onPause()
                        view?.destroy()
                    }
                }
                Handler(Looper.getMainLooper()).post(onRendererGone)
                return true
            }
        }
        loadUrl(pageUrl)
    }
    val holder = WebViewHolder(wv, destroyed)
    holderBox[0] = holder
    return holder
}

@Composable
@Suppress("LongMethod") // The WebView lifecycle, owner effect and loading overlay belong together.
internal fun DesktopWebView(
    pageUrl: String,
    token: String,
    generation: Int,
    onRendererGone: () -> Unit,
    onPageFailed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val callbackGone by rememberUpdatedState(onRendererGone)
    val callbackFailed by rememberUpdatedState(onPageFailed)
    val origin = remember(pageUrl) { DesktopPageOrigin.from(pageUrl) }
    var loaded by remember(pageUrl, generation) { mutableStateOf(false) }
    val holder = remember(pageUrl, generation, origin) {
        if (origin == null) {
            null
        } else {
            val box = arrayOfNulls<WebViewHolder>(1)
            createDesktopWebView(context, pageUrl, token, origin, {
                if (box[0]?.destroyed?.get() == true) callbackGone()
            }, {
                if (box[0]?.destroyed?.get() == false) callbackFailed()
            }, { loaded = true }, box)
        }
    }
    DisposableEffect(holder, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> holder?.webView?.onPause()
                Lifecycle.Event.ON_START -> holder?.webView?.onResume()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (holder != null && holder.destroyed.compareAndSet(false, true)) {
                (holder.webView.parent as? ViewGroup)?.removeView(holder.webView)
                runCatching {
                    holder.webView.stopLoading()
                    holder.webView.onPause()
                    holder.webView.destroy()
                }
            }
        }
    }
    if (holder == null) {
        DesktopPageFailed(onPageFailed, modifier)
        return
    }
    Box(modifier = modifier) {
        key(holder) {
            AndroidView(factory = { holder.webView }, modifier = Modifier.fillMaxSize())
        }
        if (!loaded) {
            Box(
                modifier = Modifier.matchParentSize().background(HelixPanel),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = HelixTextSecondary)
                    Text(
                        "Opening the desktop",
                        style = MaterialTheme.typography.bodyLarge,
                        color = HelixText,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }
        }
    }
}

private fun isAllowedSessionUrl(uri: Uri?, origin: DesktopPageOrigin, token: String): Boolean =
    uri != null &&
        uri.scheme?.lowercase() == origin.scheme &&
        uri.host?.lowercase() == origin.host &&
        uri.port == origin.port &&
        uri.path.orEmpty().startsWith("/plugin-api/selkies/s/$token/")

private const val HTTP_FORBIDDEN = 403

@Composable
private fun DesktopPageFailed(onPageFailed: () -> Unit, modifier: Modifier) {
    LaunchedEffect(Unit) { onPageFailed() }
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text("The desktop page could not be opened.", color = HelixTextSecondary)
    }
}
