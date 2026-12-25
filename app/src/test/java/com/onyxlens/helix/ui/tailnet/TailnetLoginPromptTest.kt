package com.onyxlens.helix.ui.tailnet

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.tailnet.TailnetStatus
import com.onyxlens.helix.ui.theme.HelixTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TailnetLoginPromptTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun loginUrl_isDisplayedForBrowserSignIn() {
        val loginUrl = "https://login.tailscale.com/a/test-sign-in"
        val status = MutableStateFlow(
            TailnetStatus(state = "NeedsLogin", loginUrl = loginUrl),
        )

        val stream = MutableStateFlow(StreamConnectionState())
        composeRule.setContent {
            HelixTheme {
                TailnetLoginPrompt(status, stream)
            }
        }

        composeRule.onNodeWithText(loginUrl).assertIsDisplayed()

        val streams = StreamConnectionState(activeTransport = StreamTransportMode.DIRECT_UDP)
        for (now in listOf(StreamConnectionStatus.Connected, StreamConnectionStatus.Reconnecting)) {
            stream.value = streams.copy(status = now)
            composeRule.onNodeWithText(loginUrl).assertDoesNotExist()
        }
        stream.value = StreamConnectionState()
        composeRule.onNodeWithText(loginUrl).assertIsDisplayed()

        composeRule.onNodeWithText("Later").performClick()
        stream.value = streams.copy(status = StreamConnectionStatus.Connected)
        composeRule.waitForIdle()
        stream.value = StreamConnectionState()
        composeRule.onNodeWithText(loginUrl).assertDoesNotExist()
    }
}
