package com.onyxlens.helix.ui.auth

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import com.onyxlens.helix.core.model.AuthentikConfig
import com.onyxlens.helix.ui.theme.HelixTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w600dp-h900dp")
class AuthScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val complete = AuthentikConfig(
        termixBaseUrl = "https://termix.example.com",
        authentikBaseUrl = "https://auth.example.com",
        prometheusBaseUrl = "",
        grafanaBaseUrl = "",
    )
    private var config by mutableStateOf(complete)
    private var loading by mutableStateOf(false)
    private var error by mutableStateOf<String?>(null)
    private var signIns = 0

    private fun show() = composeRule.setContent {
        HelixTheme { AuthScreen(config, loading, error, onSignIn = { signIns++ }, onSaveServers = { config = it }) }
    }

    private fun node(text: String) = composeRule.onNodeWithText(text)
    private fun press(text: String) = node(text).performScrollTo().performClick()
    private fun type(field: String, text: String) =
        composeRule.onNodeWithContentDescription(field).performScrollTo().performTextReplacement(text)

    @Test
    fun signIn_isOnePress_andSaysWhatWentWrong() {
        show()
        composeRule.onNodeWithContentDescription("Termix").assertDoesNotExist()
        press("Sign in with passkey")
        assertEquals(1, signIns)
        loading = true
        composeRule.waitForIdle()
        node("Sign in with passkey").assertIsNotEnabled()
        loading = false
        error = "No passkey was picked."
        composeRule.waitForIdle()
        node("No passkey was picked.").assertExists()
        node("Sign in with passkey").assertIsEnabled()
    }

    @Test
    fun withoutAddresses_theServersAreOpen_andComeFirst() {
        config = complete.copy(termixBaseUrl = "", authentikBaseUrl = "")
        show()
        node("Sign in with passkey").assertIsNotEnabled()
        type("Termix", complete.termixBaseUrl)
        type("Authentik", complete.authentikBaseUrl)
        press("Save")
        assertEquals(complete, config)
        node("Sign in with passkey").assertIsEnabled()
    }

    @Test
    fun aWrongAddress_savesNothing_andSaysWhy() {
        show()
        press("Servers")
        type("Authentik", "https://new.example.com")
        type("Termix", "termix.example.com")
        press("Save")
        node("Start with https://").assertExists()
        assertEquals("not half of it either", complete, config)
        type("Termix", " https://other.example.com ")
        press("Save")
        val after = complete.copy(
            termixBaseUrl = "https://other.example.com",
            authentikBaseUrl = "https://new.example.com",
        )
        assertEquals(after, config)
    }
}
