package com.onyxlens.helix.ui.desktop

import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.onyxlens.helix.core.model.DesktopFailure
import com.onyxlens.helix.ui.state.DesktopSession
import com.onyxlens.helix.ui.theme.HelixTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1000dp-h800dp")
class DesktopWebViewTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val readyA = DesktopSession.Ready(
        hostId = 1,
        hostName = "box-a",
        token = "token-a",
        pageUrl = "http://127.0.0.1:1111/plugin-api/selkies/s/token-a/",
        generation = 0,
    )

    private val readyB = DesktopSession.Ready(
        hostId = 2,
        hostName = "box-b",
        token = "token-b",
        pageUrl = "http://127.0.0.1:2222/plugin-api/selkies/s/token-b/",
        generation = 0,
    )

    private fun show(
        session: androidx.compose.runtime.State<DesktopSession>,
        visible: () -> Boolean = { true },
        lifecycleOwner: LifecycleOwner? = null,
        onRetry: () -> Unit = {},
        onPageFailed: (Long, String) -> Unit = { _, _ -> },
    ) {
        composeRule.setContent {
            val content: @androidx.compose.runtime.Composable () -> Unit = {
                HelixTheme {
                    if (visible()) {
                        DesktopSessionContent(
                            session = session.value,
                            onClose = {},
                            onRetry = onRetry,
                            onReload = {},
                            onSignInAgain = {},
                            onRendererGone = { _, _ -> },
                            onPageFailed = onPageFailed,
                        )
                    }
                }
            }
            if (lifecycleOwner == null) {
                content()
            } else {
                CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner, content = content)
            }
        }
        composeRule.waitForIdle()
    }

    private fun webViews(): List<WebView> {
        fun collect(view: View, out: MutableList<WebView>) {
            if (view is WebView) out += view
            val group = view as? ViewGroup ?: return
            for (index in 0 until group.childCount) collect(group.getChildAt(index), out)
        }
        val found = mutableListOf<WebView>()
        collect(composeRule.activity.window.decorView, found)
        return found
    }

    private fun loadedUrl(view: WebView): String? = shadowOf(view).lastLoadedUrl

    @Test
    fun switchingBetweenTwoReadySessions_attachesTheNewWebViewAndDestroysTheOldOne() {
        val session = mutableStateOf<DesktopSession>(readyA)
        show(session)
        val old = webViews().single()
        assertEquals(readyA.pageUrl, loadedUrl(old))

        composeRule.runOnIdle { session.value = readyB }
        composeRule.waitForIdle()

        val current = webViews().single()
        assertNotSame(old, current)
        assertEquals(readyB.pageUrl, loadedUrl(current))
        assertTrue(shadowOf(old).wasDestroyCalled())
        assertFalse(shadowOf(current).wasDestroyCalled())
    }

    @Test
    fun reloadWithANewGeneration_attachesANewWebViewAndDestroysTheOldOne() {
        val session = mutableStateOf<DesktopSession>(readyA)
        show(session)
        val old = webViews().single()

        composeRule.runOnIdle { session.value = readyA.copy(generation = 1) }
        composeRule.waitForIdle()

        val current = webViews().single()
        assertNotSame(old, current)
        assertEquals(readyA.pageUrl, loadedUrl(current))
        assertTrue(shadowOf(old).wasDestroyCalled())
        assertFalse(shadowOf(current).wasDestroyCalled())
    }

    @Test
    fun sessionReplacedWhilePaneIsHidden_showsTheNewWebViewWhenPaneReturns() {
        val session = mutableStateOf<DesktopSession>(readyA)
        val visible = mutableStateOf(true)
        show(session, visible = { visible.value })
        val old = webViews().single()

        composeRule.runOnIdle { visible.value = false }
        composeRule.waitForIdle()
        assertTrue(webViews().isEmpty())
        assertTrue(shadowOf(old).wasDestroyCalled())

        composeRule.runOnIdle {
            session.value = readyB
            visible.value = true
        }
        composeRule.waitForIdle()

        val current = webViews().single()
        assertEquals(readyB.pageUrl, loadedUrl(current))
        assertFalse(shadowOf(current).wasDestroyCalled())
    }

    @Test
    fun sessionReplacedWhileBackgrounded_attachesAndResumesTheNewWebViewOnReturn() {
        val owner = TestLifecycleOwner()
        val session = mutableStateOf<DesktopSession>(readyA)
        show(session, lifecycleOwner = owner)
        val old = webViews().single()

        composeRule.runOnUiThread { owner.registry.currentState = Lifecycle.State.CREATED }
        composeRule.waitForIdle()
        assertTrue(shadowOf(old).wasOnPauseCalled())

        composeRule.runOnIdle { session.value = readyB }
        composeRule.waitForIdle()

        val current = webViews().single()
        assertEquals(readyB.pageUrl, loadedUrl(current))
        assertTrue(shadowOf(old).wasDestroyCalled())
        assertFalse(shadowOf(current).wasDestroyCalled())

        composeRule.runOnUiThread { owner.registry.currentState = Lifecycle.State.RESUMED }
        composeRule.waitForIdle()
        assertTrue(shadowOf(current).wasOnResumeCalled())
    }

    @Test
    fun readyReplacedByFailedSession_showsTheExistingMessageWithRetryAndDestroysTheOldWebView() {
        val session = mutableStateOf<DesktopSession>(readyA)
        var retries = 0
        show(session, onRetry = { retries++ })
        val old = webViews().single()

        composeRule.runOnIdle {
            session.value = DesktopSession.Failed(
                hostId = readyA.hostId,
                hostName = readyA.hostName,
                failure = DesktopFailure(DesktopFailure.Kind.PAGE_FAILED),
                token = readyA.token,
                pageUrl = readyA.pageUrl,
            )
        }
        composeRule.waitForIdle()

        assertTrue(webViews().isEmpty())
        assertTrue(shadowOf(old).wasDestroyCalled())
        composeRule.onNodeWithText("Could not open the desktop").assertExists()
        composeRule.onNodeWithText("The desktop page did not load.").assertExists()
        composeRule.onNode(hasText("Retry") and hasClickAction()).performClick()
        assertEquals(1, retries)
    }

    @Test
    fun newSessionWithUnusablePage_destroysOldWebViewAndReportsTheFailure() {
        val session = mutableStateOf<DesktopSession>(readyA)
        val failures = mutableListOf<Pair<Long, String>>()
        show(session, onPageFailed = { host, token -> failures += host to token })
        val old = webViews().single()

        composeRule.runOnIdle {
            session.value = readyB.copy(pageUrl = "https://example.com/not-loopback")
        }
        composeRule.waitForIdle()

        assertTrue(webViews().isEmpty())
        assertTrue(shadowOf(old).wasDestroyCalled())
        assertEquals(listOf(readyB.hostId to readyB.token), failures)
        composeRule.onNodeWithText("The desktop page could not be opened.").assertExists()
    }

    private class TestLifecycleOwner : LifecycleOwner {
        val registry = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
        override val lifecycle: Lifecycle get() = registry
    }
}
