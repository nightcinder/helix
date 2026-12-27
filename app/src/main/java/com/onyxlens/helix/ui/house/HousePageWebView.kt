@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.house

import android.annotation.SuppressLint
import android.graphics.Color
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.onyxlens.helix.house.HousePageDocument
import com.onyxlens.helix.house.HousePageVariable
import java.io.ByteArrayInputStream
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive

internal const val HOUSE_PAGE_ORIGIN = "https://helix-house.invalid/"
private const val JS_BRIDGE_NAME = "__helixC4"
private const val MAX_COMMAND_LENGTH = 128
private val HEAD_TAG_REGEX = Regex("<head(\\s[^>]*)?>", RegexOption.IGNORE_CASE)

private val C4_SHIM_SCRIPT = """
    <script>
    (function () {
      "use strict";
      window.C4 = {
        sendCommand: function (cmd) {
          if (window.$JS_BRIDGE_NAME && typeof cmd === "string") {
            window.$JS_BRIDGE_NAME.sendCommand(cmd);
          }
        },
        subscribeToVariable: function (name, on) {
          if (window.$JS_BRIDGE_NAME && typeof name === "string") {
            window.$JS_BRIDGE_NAME.subscribeToVariable(name, !!on);
          }
        },
        subscribeToDataToUi: function (on) {
          if (window.$JS_BRIDGE_NAME) {
            window.$JS_BRIDGE_NAME.subscribeToDataToUi(!!on);
          }
        }
      };
    })();
    </script>
""".trimIndent()

/** Injects the `window.C4` shim immediately after `<head>` (or at the start of [html] if absent). */
internal fun injectC4Shim(html: String): String {
    val match = HEAD_TAG_REGEX.find(html)
    return if (match != null) {
        val pos = match.range.last + 1
        html.substring(0, pos) + "\n" + C4_SHIM_SCRIPT + "\n" + html.substring(pos)
    } else {
        C4_SHIM_SCRIPT + "\n" + html
    }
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

private class HelixC4JsBridge(
    private val latestVars: ConcurrentHashMap<String, String>,
    private val onCommand: (String) -> Unit,
    private val onReplayVar: (name: String, value: String) -> Unit,
) {
    @JavascriptInterface
    fun sendCommand(command: String) {
        val clean = command.trim()
        if (clean.isEmpty() || clean.length > MAX_COMMAND_LENGTH) return
        onCommand(clean)
    }

    @JavascriptInterface
    fun subscribeToVariable(name: String, enabled: Boolean) {
        if (!enabled) return
        val value = latestVars[name] ?: return
        onReplayVar(name, value)
    }

    @JavascriptInterface
    fun subscribeToDataToUi(enabled: Boolean) {
        // Variable updates arrive over the bridge websocket; nothing extra to subscribe on the WebView side.
    }
}

/**
 * Locked-down WebView for self-contained Control4 driver HTML pages fetched over the authenticated bridge.
 *
 * All external network requests and navigations are blocked; only the injected `window.C4` bridge talks back
 * to the app's allowlisted command endpoint.
 */
@SuppressLint("SetJavaScriptEnabled") // Required by Control4 driver HTML pages; external access is blocked below.
@Composable
internal fun HousePageWebView(
    document: HousePageDocument,
    onCommand: suspend (String) -> Unit,
    variableUpdates: Flow<HousePageVariable>,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentOnCommand by rememberUpdatedState(onCommand)
    val latestVars = remember(document.id) { ConcurrentHashMap<String, String>(document.variables) }
    val webView = remember(context, document.id) {
        WebView(context).apply {
            setBackgroundColor(Color.TRANSPARENT)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            val bridge = HelixC4JsBridge(
                latestVars = latestVars,
                onCommand = { cmd -> scope.launch { runCatching { currentOnCommand(cmd) } } },
                onReplayVar = { name, value ->
                    post { evaluateJavascript(buildVarDispatchJs(name, value), null) }
                },
            )
            addJavascriptInterface(bridge, JS_BRIDGE_NAME)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true

                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?,
                ): WebResourceResponse? {
                    val scheme = request?.url?.scheme?.lowercase()
                    if (scheme == "http" || scheme == "https") {
                        return WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(),
                            ByteArrayInputStream(ByteArray(0)))
                    }
                    return null
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    latestVars.forEach { (name, value) ->
                        view?.evaluateJavascript(buildVarDispatchJs(name, value), null)
                    }
                }
            }
            loadDataWithBaseURL(HOUSE_PAGE_ORIGIN, injectC4Shim(document.html), "text/html", "utf-8", null)
        }
    }

    LaunchedEffect(webView, variableUpdates) {
        variableUpdates.collect { update ->
            latestVars[update.name] = update.value
            webView.evaluateJavascript(buildVarDispatchJs(update.name, update.value), null)
        }
    }

    DisposableEffect(webView) {
        onDispose {
            webView.removeJavascriptInterface(JS_BRIDGE_NAME)
            webView.stopLoading()
            webView.loadUrl("about:blank")
            webView.destroy()
        }
    }

    AndroidView(factory = { webView }, modifier = modifier)
}
