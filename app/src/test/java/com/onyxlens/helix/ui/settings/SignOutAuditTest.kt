package com.onyxlens.helix.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.onyxlens.helix.core.model.AppDiscovery
import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.core.model.HostApp
import com.onyxlens.helix.core.model.HostAppCatalog
import com.onyxlens.helix.core.model.StreamCodec
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.core.stream.PcWaker
import com.onyxlens.helix.core.stream.WakeRefusal
import com.onyxlens.helix.ui.FakeAuthManager
import com.onyxlens.helix.ui.FakeClipboardBridge
import com.onyxlens.helix.ui.FakeHomelabRepository
import com.onyxlens.helix.ui.FakeMoonlightStreamClient
import com.onyxlens.helix.ui.FakeSpatialProbe
import com.onyxlens.helix.ui.panels.OverflowAction
import com.onyxlens.helix.ui.panels.overflowMenuEntries
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.WakeState
import com.onyxlens.helix.ui.theme.HelixTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Every Sign out entry asks the same question, and what it says is what happens. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w800dp-h900dp")
class SignOutAuditTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun accountPageAndOverflowMenus_askTheSameSignOutQuestion_andRunOnce() {
        val auth = FakeAuthManager().apply {
            _sessionState.value = AuthSessionState(isAuthenticated = true, username = "operator")
        }
        var signOuts = 0
        val displays = DisplayBackendDetector(FakeSpatialProbe())
        val dashboard = DashboardViewModel(
            authManager = auth,
            repository = FakeHomelabRepository(),
            displayBackendDetector = displays,
            onSignOut = { signOuts++ },
        )
        val stream = StreamViewModel(FakeMoonlightStreamClient(), FakeClipboardBridge())
        val state = SettingsState().apply { open(SettingsSection.ACCOUNT) }

        composeRule.setContent {
            HelixTheme { SettingsPanel(dashboard, stream, state) }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Sign out").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertCanonicalQuestionShown()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.waitForIdle()
        assertFalse(auth.signOutCalled)

        for (combo in listOf(false to false, true to false, false to true, true to true)) {
            val entries = overflowMenuEntries(canDetach = combo.first, hasTrackpad = combo.second)
            assertTrue(entries.any { it.action == OverflowAction.SIGN_OUT && it.label == "Sign out" })
        }
        composeRule.runOnIdle { state.askToSignOut(dashboard::signOut) }
        composeRule.waitForIdle()
        assertCanonicalQuestionShown()

        composeRule.runOnIdle {
            state.agree()
            state.agree()
        }
        composeRule.waitForIdle()
        assertTrue(auth.signOutCalled)
        assertEquals(1, signOuts)
    }

    @Test
    fun signOut_clearsUnsavedSettingsInSecondaryWindow() {
        val secondarySettings = SettingsState().apply {
            open(SettingsSection.SERVERS)
            type(SettingsField.TERMIX, "https://draft.example.com", saved = "")
        }
        val auth = FakeAuthManager().apply {
            _sessionState.value = AuthSessionState(isAuthenticated = true)
        }
        val dashboard = DashboardViewModel(
            authManager = auth,
            repository = FakeHomelabRepository(),
            displayBackendDetector = DisplayBackendDetector(FakeSpatialProbe()),
        )
        composeRule.setContent {
            val session by auth.sessionState.collectAsState()
            ForgetAtSignOut(secondarySettings, session.isAuthenticated)
        }
        composeRule.waitForIdle()
        assertTrue(secondarySettings.hasUnsaved)

        composeRule.runOnIdle { dashboard.signOut() }
        composeRule.waitForIdle()
        assertFalse(auth.sessionState.value.isAuthenticated)
        assertFalse("secondary window drafts cleared on sign-out", secondarySettings.hasUnsaved)
        assertFalse("secondary window settings closed on sign-out", secondarySettings.isOpen)
    }

    @Test
    fun signOut_cancelsActiveWakeAndStartThroughPcWakerSignedInFlow() {
        val client = FakeMoonlightStreamClient().apply { takesStreams = { false } }
        val stream = StreamViewModel(client, FakeClipboardBridge())
        val host = TermixHost(id = 1L, name = "desk", ip = "192.0.2.20", macAddress = "02:00:00:00:00:20")
        val signedIn = MutableStateFlow(true)
        val wakeGate = CompletableDeferred<Unit>()
        val waker = object : PcWaker {
            override val signedIn: Flow<Boolean> = signedIn
            override suspend fun wake(host: TermixHost): WakeRefusal? {
                wakeGate.await()
                return null
            }

            override suspend fun isUp(host: TermixHost): Boolean? = false
        }
        composeRule.runOnUiThread {
            stream.onLaunchScreen(shown = true)
            stream.wakeAndStart(host, waker)
        }
        composeRule.waitForIdle()
        assertTrue(stream.uiState.value.wake is WakeState.Waiting)

        signedIn.value = false
        composeRule.waitForIdle()
        assertNull("WakeAndStart cancels when signedIn flips false", stream.uiState.value.wake)
        wakeGate.complete(Unit)
    }

    @Test
    fun signOut_clearsThePickedPcAndItsApps_andKeepsTheChoices() {
        val client = FakeMoonlightStreamClient().apply {
            discovery = {
                AppDiscovery.Loaded(HostAppCatalog(listOf(HostApp(1, "Desktop")), currentGame = 0))
            }
        }
        val stream = StreamViewModel(client, FakeClipboardBridge())
        val host = TermixHost(id = 1L, name = "desk", ip = "192.0.2.20")
        var signedIn by mutableStateOf(true)
        composeRule.setContent { ForgetAtSignOut(SettingsState(), signedIn, alsoForget = stream::forgetPc) }
        composeRule.runOnUiThread {
            stream.selectHost(host)
            stream.setCodec(StreamCodec.AV1)
        }
        composeRule.waitForIdle()
        assertTrue(stream.uiState.value.appPicker.apps.isNotEmpty())

        signedIn = false
        composeRule.waitForIdle()
        assertNull(stream.uiState.value.selectedHost)
        assertTrue(stream.uiState.value.appPicker.apps.isEmpty())
        assertEquals(StreamCodec.AV1, stream.uiState.value.config.codec)
    }

    private fun assertCanonicalQuestionShown() {
        composeRule.onNodeWithText("Sign out of Helix?").assertExists()
        composeRule.onNodeWithText(
            "This ends the stream and closes the terminals. Text that is not saved is lost, in every window.",
        ).assertExists()
        composeRule.onNodeWithText("Cancel").assertExists()
    }
}
