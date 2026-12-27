@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.house

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.onyxlens.helix.house.HousePageDocument
import com.onyxlens.helix.house.HousePageVariable
import java.io.ByteArrayInputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

internal const val HOUSE_PAGE_ORIGIN = "https://helix-house.invalid/"
private const val CHANNEL_INIT_MSG = "__helixC4Init"
private const val MAX_COMMAND_LENGTH = 128
private const val MAX_QUEUED_MESSAGES = 64
private const val HTTP_FORBIDDEN = 403
private val LEADING_DOCTYPE_REGEX = Regex("""^\uFEFF?\s*(<!doctype\s[^>]*>)?""", RegexOption.IGNORE_CASE)

private const val CSP_META =
    """<meta http-equiv="Content-Security-Policy" content="default-src 'none'; """ +
        """base-uri 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:; font-src data:; """ +
        """form-action 'none'">"""

private val C4_SHIM_SCRIPT = """
    <script>
    (function () {
      "use strict";
      var port = null;
      var queue = [];
      function post(msg) {
        if (port) {
          port.postMessage(JSON.stringify(msg));
        } else if (queue.length < $MAX_QUEUED_MESSAGES) {
          queue.push(msg);
        }
      }
      window.addEventListener("message", function (ev) {
        if (ev.data === "$CHANNEL_INIT_MSG" && ev.ports && ev.ports[0]) {
          port = ev.ports[0];
          if (port.start) { port.start(); }
          while (queue.length > 0) {
            port.postMessage(JSON.stringify(queue.shift()));
          }
        }
      });
      window.C4 = {
        sendCommand: function (cmd) {
          if (typeof cmd === "string") {
            post({ op: "cmd", cmd: cmd });
          }
        },
        subscribeToVariable: function (name, on) {
          if (typeof name === "string") {
            post({ op: "sub", name: name, on: !!on });
          }
        },
        subscribeToDataToUi: function () {}
      };
    })();
    </script>
""".trimIndent()

/**
 * Prepends `<!DOCTYPE html>`, a strict CSP meta tag, and the `window.C4` shim at the very start of [html]
 * (stripping any leading BOM/whitespace/doctype so the document never enters quirks mode or misfires on a
 * `<head>` string inside comments or scripts).
 */
internal fun injectC4Shim(html: String): String {
    val body = LEADING_DOCTYPE_REGEX.replaceFirst(html, "")
    return listOf("<!DOCTYPE html>", CSP_META, C4_SHIM_SCRIPT, body).joinToString("\n")
}

/** Builds safe JavaScript to deliver a variable update to the driver page's `window.onVariable` handler. */
internal fun buildVarDispatchJs(name: String, value: String): String {
    val safeName = jsStringLiteral(name)
    val safeValue = jsStringLiteral(value)
    return "window.onVariable && window.onVariable($safeName, $safeValue);"
}

private fun jsStringLiteral(value: String): String =
    JsonPrimitive(value).toString()
        .replace("</", "<\\/")
        .replace("\u2028", "\\u2028")
        .replace("\u2029", "\\u2029")

/** Parses one JSON message sent from the injected `window.C4` shim over its `MessagePort`. */
internal fun handleHouseWebMessage(
    raw: String?,
    latestVars: Map<String, String>,
    onCommand: (String) -> Unit,
    onReplayVar: (name: String, value: String) -> Unit,
) {
    val obj = raw?.let { text -> runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() }
    when ((obj?.get("op") as? JsonPrimitive)?.contentOrNull) {
        "cmd" -> {
            val clean = (obj?.get("cmd") as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (clean.isNotEmpty() && clean.length <= MAX_COMMAND_LENGTH) {
                onCommand(clean)
            }
        }
        "sub" -> {
            val enabled = (obj?.get("on") as? JsonPrimitive)?.booleanOrNull == true
            val name = (obj?.get("name") as? JsonPrimitive)?.contentOrNull
            val value = if (enabled && name != null) latestVars[name] else null
            if (name != null && value != null) {
                onReplayVar(name, value)
            }
        }
    }
}

private class HouseWebViewHolder(
    val webView: WebView,
    val latestVars: ConcurrentHashMap<String, String>,
    val activePort: AtomicReference<WebMessagePort?>,
    val destroyed: AtomicBoolean,
)

private fun buildHouseWebViewClient(
    latestVars: ConcurrentHashMap<String, String>,
    activePort: AtomicReference<WebMessagePort?>,
    destroyed: AtomicBoolean,
    onCommand: (String) -> Unit,
    onRendererGone: () -> Unit,
): WebViewClient = object : WebViewClient() {
    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true

    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? =
        // Default-deny: allow only inline data: URIs (used for driver cover art).
        if (request?.url?.scheme?.lowercase(Locale.US) == "data") {
            null
        } else {
            WebResourceResponse(
                "text/plain",
                "utf-8",
                HTTP_FORBIDDEN,
                "Forbidden",
                emptyMap(),
                ByteArrayInputStream(ByteArray(0)),
            )
        }

    override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
        activePort.getAndSet(null)?.close()
        if (destroyed.compareAndSet(false, true)) {
            (view?.parent as? ViewGroup)?.removeView(view)
            view?.stopLoading()
            view?.onPause()
            view?.destroy()
        }
        // Dispatch via the main looper: View.post on a detached/destroyed view never runs.
        Handler(Looper.getMainLooper()).post(onRendererGone)
        return true
    }

    override fun onPageFinished(view: WebView?, url: String?) {
        if (view == null || destroyed.get()) return
        val channel = view.createWebMessageChannel()
        activePort.getAndSet(channel[0])?.close()
        channel[0].setWebMessageCallback(
            object : WebMessagePort.WebMessageCallback() {
                override fun onMessage(port: WebMessagePort?, message: WebMessage?) {
                    if (destroyed.get()) return
                    handleHouseWebMessage(
                        raw = message?.data,
                        latestVars = latestVars,
                        onCommand = onCommand,
                        onReplayVar = { name, value ->
                            Handler(Looper.getMainLooper()).post {
                                if (!destroyed.get()) {
                                    view.evaluateJavascript(buildVarDispatchJs(name, value), null)
                                }
                            }
                        },
                    )
                }
            },
        )
        view.postWebMessage(WebMessage(CHANNEL_INIT_MSG, arrayOf(channel[1])), Uri.parse(HOUSE_PAGE_ORIGIN))
        latestVars.forEach { (name, value) -> view.evaluateJavascript(buildVarDispatchJs(name, value), null) }
    }
}

@SuppressLint("SetJavaScriptEnabled") // Required by Control4 driver HTML pages; external access is blocked below.
private fun createHouseWebViewHolder(
    context: Context,
    document: HousePageDocument,
    onCommand: (String) -> Unit,
    onRendererGone: () -> Unit,
): HouseWebViewHolder {
    val latestVars = ConcurrentHashMap<String, String>(document.variables)
    val activePort = AtomicReference<WebMessagePort?>(null)
    val destroyed = AtomicBoolean(false)
    val wv = WebView(context).apply {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        setBackgroundColor(Color.TRANSPARENT)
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
            cacheMode = WebSettings.LOAD_NO_CACHE
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        webViewClient = buildHouseWebViewClient(latestVars, activePort, destroyed, onCommand, onRendererGone)
        loadDataWithBaseURL(HOUSE_PAGE_ORIGIN, injectC4Shim(document.html), "text/html", "utf-8", null)
    }
    return HouseWebViewHolder(wv, latestVars, activePort, destroyed)
}

/**
 * Locked-down WebView for self-contained Control4 driver HTML pages fetched over the authenticated bridge.
 *
 * A strict CSP meta tag and default-deny `shouldInterceptRequest` block HTTP/HTTPS/WebSocket/form/base-URI/subresource
 * loads. Only a `MessagePort` transferred to [HOUSE_PAGE_ORIGIN] carries allowlisted driver commands and variable
 * replays. WebRTC is **not** blocked at the WebView/CSP engine level (CSP `connect-src` does not govern WebRTC and
 * child frames get fresh globals); this is an accepted limitation because only authenticated, user-owned `c4-bridge`
 * driver HTML is loaded.
 */
@Composable
internal fun HousePageWebView(
    document: HousePageDocument,
    onCommand: (String) -> Unit,
    variableUpdates: Flow<HousePageVariable>,
    onRendererGone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val currentOnCommand by rememberUpdatedState(onCommand)
    val currentOnRendererGone by rememberUpdatedState(onRendererGone)
    val holder = remember(context, document) {
        createHouseWebViewHolder(
            context = context,
            document = document,
            onCommand = { cmd -> currentOnCommand(cmd) },
            onRendererGone = { currentOnRendererGone() },
        )
    }

    LaunchedEffect(holder, variableUpdates) {
        variableUpdates.collect { update ->
            holder.latestVars[update.name] = update.value
            if (!holder.destroyed.get()) {
                holder.webView.evaluateJavascript(buildVarDispatchJs(update.name, update.value), null)
            }
        }
    }

    DisposableEffect(holder) {
        onDispose {
            holder.activePort.getAndSet(null)?.close()
            if (holder.destroyed.compareAndSet(false, true)) {
                (holder.webView.parent as? ViewGroup)?.removeView(holder.webView)
                holder.webView.stopLoading()
                holder.webView.onPause()
                holder.webView.destroy()
            }
        }
    }

    key(holder) {
        AndroidView(factory = { holder.webView }, modifier = modifier)
    }
}
