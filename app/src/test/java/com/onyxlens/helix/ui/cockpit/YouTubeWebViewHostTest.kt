package com.onyxlens.helix.ui.cockpit

import android.view.View
import android.view.ViewGroup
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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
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

    @Test
    fun whenThePageProcessEnds_thePageSaysSo_andReloadStartsOver() {
        show()
        val view = webView()
        composeRule.runOnUiThread { assertEquals(true, shadowOf(view).webViewClient.onRenderProcessGone(view, null)) }
        composeRule.onNodeWithText("YouTube stopped. Press Reload.").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Reload YouTube").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("YouTube stopped. Press Reload.").assertDoesNotExist()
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
