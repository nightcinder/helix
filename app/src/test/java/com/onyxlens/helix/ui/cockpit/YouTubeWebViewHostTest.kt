package com.onyxlens.helix.ui.cockpit

import android.net.Uri
import android.net.http.SslCertificate
import android.net.http.SslError
import android.view.View
import android.view.ViewGroup
import android.webkit.RecordingSslErrorHandler
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.onyxlens.helix.media.youtube.PAUSE_VIDEOS_JS
import com.onyxlens.helix.media.youtube.RESUME_VIDEO_JS
import com.onyxlens.helix.media.youtube.SponsorBlockClient
import com.onyxlens.helix.ui.theme.HelixTheme
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit
import org.robolectric.annotation.Config

/** The page itself is YouTube's. Here its reports arrive through the bridge as the script sends them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class YouTubeWebViewHostTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var starts = 0

    private fun show(): YouTubeWebViewHost {
        val host = YouTubeWebViewHost(
            lifecycle = composeRule.activity.lifecycle,
            sponsorBlockClient = SponsorBlockClient(OkHttpClient()),
            onVideoStarted = { starts++ },
        )
        val state = EmbeddedMediaState(
            placement = MediaPlacement.COMPACT,
            hasVideo = false,
            canPlayVideo = true,
            onOpenSettings = {},
            onToggleExpand = {},
        )
        composeRule.setContent {
            HelixTheme {
                Column {
                    Row { host.BarActions() }
                    host.Content(state, Modifier.weight(1f))
                }
            }
        }
        composeRule.waitForIdle()
        return host
    }

    private fun webView(): WebView {
        fun find(view: View): WebView? {
            val group = view as? ViewGroup
            return view as? WebView
                ?: group?.let { (0 until it.childCount).firstNotNullOfOrNull { i -> find(it.getChildAt(i)) } }
        }
        return requireNotNull(find(composeRule.activity.window.decorView))
    }

    /** What the script of the page calls. */
    private fun WebView.say(method: String, playing: Boolean) = composeRule.runOnUiThread {
        val bridge = requireNotNull(shadowOf(this).getJavascriptInterface("HelixYouTube"))
        val call = bridge.javaClass.getMethod(method, Boolean::class.javaPrimitiveType)
        call.isAccessible = true
        call.invoke(bridge, playing)
        shadowOf(android.os.Looper.getMainLooper()).idle()
    }

    private fun WebView.move() = composeRule.runOnUiThread {
        val parent = parent as ViewGroup
        parent.removeView(this)
        parent.addView(this)
    }

    @Test
    fun aPlayingVideoIsAskedToPlayOnAfterAMove() {
        show()
        val view = webView()
        view.say("onPlaybackStateChanged", true)
        view.move()
        assertEquals(RESUME_VIDEO_JS, shadowOf(view).lastEvaluatedJavascript)
        view.say("onPlaybackStateChanged", false)
        view.say("onResumed", true)
        assertEquals(1, starts)
    }

    @Test
    fun aPausedVideoIsLeftAloneByAMove() {
        show()
        val view = webView()
        view.say("onPlaybackStateChanged", true)
        view.say("onPlaybackStateChanged", false)
        view.move()
        assertNotEquals(RESUME_VIDEO_JS, shadowOf(view).lastEvaluatedJavascript)
    }

    @Test
    fun musicStopsTheVideoOnly_leavingStopsThePageToo() {
        val host = show()
        val view = webView()
        composeRule.runOnUiThread { host.yieldSound() }
        composeRule.waitForIdle()
        assertEquals(PAUSE_VIDEOS_JS, shadowOf(view).lastEvaluatedJavascript)
        assertEquals(false, shadowOf(view).wasOnPauseCalled())

        composeRule.runOnUiThread { host.pauseVideo() }
        composeRule.waitForIdle()
        assertEquals(true, shadowOf(view).wasOnPauseCalled())
    }

    private fun request(mainFrame: Boolean) = object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse("https://www.youtube.com/")
        override fun isForMainFrame(): Boolean = mainFrame
        override fun isRedirect(): Boolean = false
        override fun hasGesture(): Boolean = false
        override fun getMethod(): String = "GET"
        override fun getRequestHeaders(): MutableMap<String, String> = mutableMapOf()
    }

    @Test
    fun aMainFrameLoadFailure_showsTheMessage_andReloadStartsOver() {
        show()
        val view = webView()
        composeRule.runOnUiThread {
            shadowOf(view).webViewClient.onReceivedError(view, request(mainFrame = true), null)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("YouTube did not load.").assertIsDisplayed()
        composeRule.onNodeWithText("Could not load YouTube.").assertIsDisplayed()

        composeRule.onNodeWithText("Reload YouTube").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("YouTube did not load.").assertDoesNotExist()
        assertEquals(1, shadowOf(view).reloadInvocations)
    }

    @Test
    fun aSlowLoad_timesOutWithAClearReason_andReloadRetries() {
        show()
        val view = webView()
        ShadowLooper.idleMainLooper(21, TimeUnit.SECONDS)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("YouTube did not load.").assertIsDisplayed()
        composeRule.onNodeWithText("YouTube did not load in time.").assertIsDisplayed()

        composeRule.onNodeWithText("Reload YouTube").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("YouTube did not load in time.").assertDoesNotExist()
        composeRule.onNodeWithText("Loading YouTube…").assertIsDisplayed()
        assertEquals(1, shadowOf(view).reloadInvocations)
    }

    @Test
    fun aMainFrameHttpError_showsTheMessage() {
        show()
        val view = webView()
        val response = WebResourceResponse(
            "text/html", "utf-8", 503, "Unavailable", emptyMap(), java.io.ByteArrayInputStream(ByteArray(0)),
        )
        composeRule.runOnUiThread {
            shadowOf(view).webViewClient.onReceivedHttpError(view, request(mainFrame = true), response)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("YouTube did not load.").assertIsDisplayed()
        composeRule.onNodeWithText("YouTube answered HTTP 503.").assertIsDisplayed()
    }

    @Suppress("DEPRECATION", "Deprecation")
    @Test
    fun anSslError_cancelsTheLoad_andShowsTheMessage() {
        show()
        val view = webView()
        val handler = RecordingSslErrorHandler()
        val certificate = SslCertificate(
            "www.youtube.com",
            "Unknown",
            java.util.Date(1577836800000L),
            java.util.Date(1893456000000L),
        )
        val error = SslError(SslError.SSL_UNTRUSTED, certificate)
        composeRule.runOnUiThread {
            shadowOf(view).webViewClient.onReceivedSslError(view, handler, error)
        }
        composeRule.waitForIdle()
        assertTrue("the bad certificate is not proceeded past", handler.cancelled)
        assertFalse(handler.proceeded)
        composeRule.onNodeWithText("YouTube did not load.").assertIsDisplayed()

        composeRule.onNodeWithText("Reload YouTube").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("YouTube did not load.").assertDoesNotExist()
        assertEquals(1, shadowOf(view).reloadInvocations)
    }

    @Test
    fun aSubresourceFailure_keepsThePage() {
        show()
        val view = webView()
        composeRule.runOnUiThread {
            shadowOf(view).webViewClient.onReceivedError(view, request(mainFrame = false), null)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("YouTube did not load.").assertDoesNotExist()
        assertSame(view, webView())
    }

    @Test
    fun whenThePageProcessEnds_thePageSaysSo_andReloadStartsOver() {
        show()
        val view = webView()
        composeRule.runOnUiThread { assertEquals(true, shadowOf(view).webViewClient.onRenderProcessGone(view, null)) }
        composeRule.onNodeWithText("YouTube did not load.").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Reload YouTube").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("YouTube did not load.").assertDoesNotExist()
        assertNotSame(view, webView())
    }

    @Test
    fun previousPage_showsOnlyWhenYouTubeHasOne_andTheBackKeyUsesItFirst() {
        show()
        composeRule.onNodeWithText("Previous page").assertDoesNotExist()
        val view = webView()
        composeRule.runOnUiThread {
            shadowOf(view).setCanGoBack(true)
            shadowOf(view).webViewClient.doUpdateVisitedHistory(view, "https://m.youtube.com/watch?v=1", false)
        }
        composeRule.onNodeWithText("Previous page").performClick()
        composeRule.runOnIdle { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
        assertEquals(2, shadowOf(view).goBackInvocations)
    }
}
