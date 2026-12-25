package com.onyxlens.helix.ui.tailnet

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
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

        composeRule.setContent {
            HelixTheme {
                TailnetLoginPrompt(status)
            }
        }

        composeRule.onNodeWithText(loginUrl).assertIsDisplayed()
        status.value = status.value.copy(quiet = true)
        composeRule.onNodeWithText(loginUrl).assertDoesNotExist()
    }
}
