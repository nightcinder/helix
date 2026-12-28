package com.onyxlens.helix.ui.desktop

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.onyxlens.helix.core.model.DesktopFailure
import com.onyxlens.helix.ui.state.DesktopSession
import com.onyxlens.helix.ui.theme.HelixTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1000dp-h800dp")
class DesktopSessionContentTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var closed = 0

    private fun show(
        session: DesktopSession,
        onRetry: () -> Unit = {},
        onReload: () -> Unit = {},
        onSignIn: () -> Unit = {},
    ) {
        composeRule.setContent {
            HelixTheme {
                DesktopSessionContent(
                    session = session,
                    onClose = { closed++ },
                    onRetry = onRetry,
                    onReload = onReload,
                    onSignInAgain = onSignIn,
                    onRendererGone = { _, _ -> },
                    onPageFailed = { _, _ -> },
                )
            }
        }
    }

    @Test
    fun launching_showsHostAndClose_noBlankView() {
        show(DesktopSession.Launching(hostId = 1, hostName = "box"))
        composeRule.onNodeWithText("Opening the desktop on box").assertExists()
        composeRule.onNode(hasText("Close") and hasClickAction()).performClick()
        assertEquals(1, closed)
    }

    @Test
    fun signedOut_showsSignInAgainMessageAndAction() {
        var signIns = 0
        show(
            DesktopSession.Failed(1, "box", DesktopFailure(DesktopFailure.Kind.SIGNED_OUT), token = "t"),
            onSignIn = { signIns++ },
        )
        composeRule.onNodeWithText("Sign in to Termix again, then try again.").assertExists()
        composeRule.onNode(hasText("Sign in again") and hasClickAction()).performClick()
        assertEquals(1, signIns)
    }

    @Test
    fun rendererDeath_offersReload() {
        var reloads = 0
        show(
            DesktopSession.Failed(
                1, "box", DesktopFailure(DesktopFailure.Kind.RENDERER_DIED), token = "t",
                pageUrl = "http://127.0.0.1:1/plugin-api/selkies/s/t/",
            ),
            onReload = { reloads++ },
        )
        composeRule.onNodeWithText("Its page process ended. Reload it to continue.").assertExists()
        composeRule.onNode(hasText("Reload") and hasClickAction()).performClick()
        assertEquals(1, reloads)
    }

    @Test
    fun unreachable_showsReasonRetryAndClose() {
        var retries = 0
        show(
            DesktopSession.Failed(
                1, "box",
                DesktopFailure(DesktopFailure.Kind.UNREACHABLE, "Off-LAN access requires Tailscale."),
            ),
            onRetry = { retries++ },
        )
        composeRule.onNodeWithText("Off-LAN access requires Tailscale.").assertExists()
        composeRule.onNode(hasText("Retry") and hasClickAction()).performClick()
        composeRule.onNode(hasText("Close") and hasClickAction()).performClick()
        assertEquals(1, retries)
        assertEquals(1, closed)
    }
}
