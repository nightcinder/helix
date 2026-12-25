package com.onyxlens.helix.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.onyxlens.helix.core.auth.AuthManager
import com.onyxlens.helix.core.model.AuthError
import com.onyxlens.helix.core.model.AuthPhase
import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.core.model.AuthentikConfig
import com.onyxlens.helix.core.model.DataStatus
import com.onyxlens.helix.core.model.StreamCodec
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamResolution
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.ui.FakeAuthManager
import com.onyxlens.helix.ui.FakeClipboardBridge
import com.onyxlens.helix.ui.FakeHomelabRepository
import com.onyxlens.helix.ui.FakeMoonlightStreamClient
import com.onyxlens.helix.ui.FakeSpatialProbe
import com.onyxlens.helix.ui.layout.CockpitLayoutManager
import com.onyxlens.helix.ui.layout.CockpitLayoutMode
import com.onyxlens.helix.ui.layout.CockpitLayoutStore
import com.onyxlens.helix.ui.layout.LocalCockpitLayoutManager
import com.onyxlens.helix.ui.spotify.LocalSpotifyViewModel
import com.onyxlens.helix.ui.spotify.SpotifyRig
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1200dp-h900dp")
class SettingsPagesTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val config = AuthentikConfig(
        termixBaseUrl = "https://termix.example.com",
        authentikBaseUrl = "https://auth.example.com",
        prometheusBaseUrl = "https://prometheus.example.com",
        grafanaBaseUrl = "",
    )
    private val signedIn = AuthSessionState(
        phase = AuthPhase.AUTHENTICATED,
        config = config,
        isAuthenticated = true,
        isDekUnlocked = true,
        username = "someone",
    )
    private val auth = FakeAuthManager().apply { _sessionState.value = signedIn }
    private var signIns = 0
    private var dataStatusAnswer: Result<DataStatus> = Result.success(DataStatus(unlocked = true))
    private var saveFailure: Throwable? = null

    /** What the passkey question ends with; it waits until the test says so. */
    private var passkey = CompletableDeferred<AuthSessionState>()
    private val manager = object : AuthManager by auth {
        override suspend fun signInWithPasskey(config: AuthentikConfig?): Result<AuthSessionState> {
            signIns++
            auth._sessionState.value =
                auth._sessionState.value.copy(phase = AuthPhase.AUTHENTICATING_PASSKEY, lastError = null)
            auth._sessionState.value = passkey.await()
            return Result.success(auth._sessionState.value)
        }

        override suspend fun checkDataStatus(): Result<DataStatus> = dataStatusAnswer

        override suspend fun updateConfig(config: AuthentikConfig) {
            saveFailure?.let { throw it }
            auth.updateConfig(config)
        }
    }
    private val client = FakeMoonlightStreamClient()
    private val stream by lazy { StreamViewModel(client, FakeClipboardBridge()) }
    private val spotify = SpotifyRig(signedIn = false, clientId = "")
    private val state = SettingsState()
    private lateinit var dashboard: DashboardViewModel
    private val layout by lazy { CockpitLayoutManager(NoStore, composeRule.activity.lifecycleScope) }
    private var width by mutableIntStateOf(WIDE)

    @After
    fun tearDown() = spotify.close()

    private fun show(section: SettingsSection, width: Int = WIDE) {
        this.width = width
        state.open(section)
        val displays = DisplayBackendDetector(FakeSpatialProbe())
        dashboard = DashboardViewModel(manager, FakeHomelabRepository(), displays)
        composeRule.setContent {
            HelixTheme {
                CompositionLocalProvider(
                    LocalSpotifyViewModel provides spotify.viewModel,
                    LocalCockpitLayoutManager provides layout,
                ) {
                    val size = Modifier.size(this@SettingsPagesTest.width.dp, 680.dp)
                    if (state.isOpen) SettingsPanel(dashboard, stream, state, size)
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun press(text: String) {
        composeRule.onNodeWithText(text).performScrollTo().performClick()
        composeRule.waitForIdle()
    }

    /** For what stands outside the page, where nothing scrolls. */
    private fun pressOutside(text: String) {
        composeRule.onNodeWithText(text).performClick()
        composeRule.waitForIdle()
    }

    private fun shows(text: String) = composeRule.onNodeWithText(text).assertExists()
    private fun showsNot(text: String) = composeRule.onNodeWithText(text).assertDoesNotExist()
    private fun field(name: String) = composeRule.onNodeWithContentDescription(name).performScrollTo()

    @Test
    fun aPage_isBesideTheList_orBehindIt() {
        show(SettingsSection.LAYOUT)
        composeRule.onNode(isSelectable() and isSelected() and hasText("Layout")).assertExists()
        composeRule.onNode(isSelectable() and hasText("Servers") and hasText("3 set")).assertExists()
        showsNot("All settings")
        composeRule.runOnIdle { width = NARROW }
        composeRule.waitForIdle()
        composeRule.onNode(isSelectable() and hasText("Servers")).assertDoesNotExist()
        pressOutside("All settings")
        composeRule.onNode(isSelectable() and isSelected()).assertDoesNotExist()
        composeRule.onNode(isSelectable() and hasText("Servers")).assertExists()
    }

    @Test
    fun anotherLayout_isPickedOnce_andClosesTheSettings() {
        show(SettingsSection.LAYOUT)
        composeRule.onNode(isSelectable() and hasText("Panels") and !hasText("Layout")).performClick()
        assertTrue("it is that one already", state.isOpen)
        press("Tree")
        assertEquals(CockpitLayoutMode.TREE, layout.mode.value)
        assertFalse(state.isOpen)
    }

    @Test
    fun mediaPage_neverPromisesMusicResume_andSetUpLeadsToAbout() {
        show(SettingsSection.MEDIA)
        shows("Needs a client ID, under About")
        shows("Pauses Spotify when a video starts")
        composeRule.onNodeWithText("comes back", substring = true, ignoreCase = true).assertDoesNotExist()
        press("Set up")
        field("Spotify client ID").assertExists()
        for (built in listOf("Termix", "Authentik", "Prometheus", "Grafana", "Jellyfin")) {
            composeRule.onNode(hasText(built) and (hasText("Set") or hasText("Not set"))).assertExists()
        }
    }

    @Test
    fun mediaPage_stopsWatchingSpotifyWhenBackgrounded() {
        show(SettingsSection.MEDIA)
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        composeRule.waitForIdle()
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        composeRule.waitForIdle()
        shows("Pause Spotify for video")
    }

    @Test
    fun aWrongAddress_savesNothing_andSaysWhyNextToTheField() {
        show(SettingsSection.SERVERS)
        field("Termix").performTextReplacement("termix.example.com")
        field("Grafana, optional").performTextReplacement("https://grafana.example.com")
        shows("Not saved yet")
        showsNot("Start with https://")
        press("Save")
        shows("Start with https://")
        assertEquals("not half of it either", config, auth._sessionState.value.config)

        field("Termix").performTextReplacement("")
        press("Save")
        shows("Helix needs this address.")

        field("Termix").performTextReplacement("https://termix.example.com/a b")
        press("Save")
        shows("An address has no spaces.")
        assertEquals(config, auth._sessionState.value.config)

        field("Termix").performTextReplacement("https://new.example.com")
        press("Save")
        val saved = config.copy(
            termixBaseUrl = "https://new.example.com",
            grafanaBaseUrl = "https://grafana.example.com",
        )
        assertEquals(saved, auth._sessionState.value.config)
        shows("Saved")
        showsNot("Not saved yet")
        assertFalse(state.hasUnsaved)
    }

    @Test
    fun closingWithUnsavedText_asksOnce_andTypingGoesOn() {
        show(SettingsSection.SERVERS)
        field("Authentik").performTextReplacement("https://a.example.com")
        composeRule.onNodeWithContentDescription("Authentik").assertIsFocused()
        composeRule.onNodeWithContentDescription("Close settings").performClick()
        shows("Leave without saving?")
        assertTrue(state.isOpen)

        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
        showsNot("Leave without saving?")
        assertTrue("Back is an answer to the question only", state.isOpen)

        composeRule.onNodeWithContentDescription("Close settings").performClick()
        pressOutside("Leave")
        assertFalse(state.isOpen)
        assertEquals(config, auth._sessionState.value.config)
    }

    @Test
    fun aWrongSpotifyId_isRefusedNextToTheField() {
        show(SettingsSection.MEDIA)
        press("Set up")
        field("Spotify client ID").performTextReplacement("no id")
        press("Save")
        shows("This is not a Spotify client ID.")
        shows("Not saved yet")
        // Switching to Media must not show the invalid client ID error a second time.
        composeRule.onNode(isSelectable() and hasText("Media")).performClick()
        composeRule.waitForIdle()
        showsNot("This is not a Spotify client ID.")
        composeRule.onNode(isSelectable() and hasText("About")).performClick()
        composeRule.waitForIdle()
        val id = "abcdef0123456789abcdef0123456789"
        field("Spotify client ID").performTextReplacement(id)
        press("Save")
        shows("Saved")
        assertEquals(id, spotify.viewModel.uiState.value.clientIdOverride)
    }

    @Test
    fun aSaveThatFails_keepsWhatWasTyped_andDoesNotSaySaved() {
        saveFailure = IOException("disk full")
        show(SettingsSection.SERVERS)
        field("Termix").performTextReplacement("https://slow.example.com")
        press("Save")
        showsNot("Saved")
        shows("Not saved yet")
        assertTrue(state.hasUnsaved)
        assertEquals("The addresses are not saved. disk full", dashboard.uiState.value.errorMessage)
    }

    @Test
    fun aChoice_isMadeOnce_andARunningStreamIsWarnedAbout() {
        stream.selectHost(PC)
        show(SettingsSection.STREAM)
        shows("For desk")
        press("HEVC")
        assertNull("nothing changed", client.updatedConfig)
        press("AV1")
        assertEquals(StreamCodec.AV1, client.updatedConfig?.codec)
        press("Resolution")
        press("4K (16:9)")
        assertEquals(StreamResolution.UHD_4K, client.updatedConfig?.resolution)
        composeRule.onNode(isSelectable() and hasText("AV1, 4K")).assertExists()

        client._state.value = StreamConnectionState(StreamConnectionStatus.Connected, targetHostIp = PC.ip)
        composeRule.waitForIdle()
        shows(StreamNow.RUNNING.note.orEmpty())
        client._state.value = StreamConnectionState(StreamConnectionStatus.Connected, targetHostIp = "192.0.2.99")
        composeRule.waitForIdle()
        shows(StreamNow.OTHER_PC.note.orEmpty())
        composeRule.onNode(isSelectable() and hasText("H.264")).assertDoesNotExist()
    }

    @Test
    fun forget_asksOnce_andNotWhileAStreamRuns() {
        stream.selectHost(PC)
        show(SettingsSection.STREAM)
        press("Forget")
        shows("Forget desk?")
        client._state.value = StreamConnectionState(StreamConnectionStatus.Connected, targetHostIp = PC.ip)
        composeRule.waitForIdle()
        showsNot("Forget desk?")
        showsNot("Forget")

        client._state.value = StreamConnectionState()
        composeRule.waitForIdle()
        showsNot("Forget desk?")
        press("Forget")
        press("Forget")
        assertEquals(1, client.forgetPairingCalls)
    }

    @Test
    fun aLockedKey_isUnlockedBySigningInAgain() {
        auth._sessionState.value = signedIn.copy(phase = AuthPhase.DEK_EXPIRED, isDekUnlocked = false)
        show(SettingsSection.ACCOUNT)
        shows("Locked, so terminals stay closed")
        press("Sign in again")
        shows("Signing in")
        composeRule.onNodeWithText("Sign in again").assertIsNotEnabled()
        assertEquals(1, signIns)

        passkey.complete(signedIn)
        composeRule.waitForIdle()
        showsNot("Sign in again")
        shows("Unlocked")
    }

    @Test
    fun aCancelledSignIn_saysSo_andCanBeTriedAgain() {
        auth._sessionState.value = signedIn.copy(phase = AuthPhase.DEK_EXPIRED, isDekUnlocked = false)
        show(SettingsSection.ACCOUNT)
        press("Sign in again")
        val cancelled = signedIn.copy(
            phase = AuthPhase.ERROR,
            isDekUnlocked = false,
            lastError = AuthError.PasskeyCancelled(),
        )
        passkey.complete(cancelled)
        composeRule.waitForIdle()
        shows("The sign-in was cancelled.")

        passkey = CompletableDeferred()
        press("Sign in again")
        assertEquals(2, signIns)
        showsNot("The sign-in was cancelled.")
    }

    @Test
    fun checkAgain_tellsWhatTermixSays_andReportsNoAnswer() {
        auth._sessionState.value = signedIn.copy(isDekUnlocked = false)
        show(SettingsSection.ACCOUNT)
        composeRule.onNode(hasText("Terminal key") and hasText("Not checked yet")).assertExists()
        press("Check again")
        assertTrue(auth.silentRefreshCalled)
        composeRule.onNode(hasText("Terminal key") and hasText("Unlocked")).assertExists()

        dataStatusAnswer = Result.failure(IOException("timeout"))
        press("Check again")
        shows("The check did not work. timeout")
        composeRule.onNodeWithText("Check again").assertExists()
    }

    @Test
    fun signOut_asksOnce_inPlace() {
        show(SettingsSection.ACCOUNT)
        shows("Signed in as someone")
        press("Sign out")
        shows("Sign out of Helix?")
        pressOutside("Cancel")
        assertFalse(auth.signOutCalled)
        press("Sign out")
        pressOutside("Sign out")
        assertTrue(auth.signOutCalled)
    }

    @Test
    fun aWindowThatOutlivesTheSignIn_offersNoAccountActions() {
        show(SettingsSection.ACCOUNT)
        auth._sessionState.value = AuthSessionState()
        composeRule.waitForIdle()
        shows("Sign in in the main window of Helix")
        for (gone in listOf("Signed in as someone", "Sign out", "Sign in again", "Check again")) showsNot(gone)
    }

    /** Every page has to work in the side column of the glasses. */
    @Test
    fun inTheNarrowestColumn_theButtonsAreStillThere() {
        auth._sessionState.value = signedIn.copy(phase = AuthPhase.DEK_EXPIRED, isDekUnlocked = false)
        stream.selectHost(PC)
        show(SettingsSection.ACCOUNT, width = NARROW)
        for (button in listOf("Sign out", "Sign in again", "Check again")) {
            composeRule.onNodeWithText(button).performScrollTo()
            val bounds = composeRule.onNodeWithText(button).fetchSemanticsNode().boundsInRoot
            assertTrue(button, bounds.width > 0 && bounds.right <= NARROW * composeRule.density.density)
        }
        pressOutside("All settings")
        press("Stream")
        for (choice in listOf("Automatic", "Tailscale", "H.264")) press(choice)
        pressOutside("All settings")
        press("Servers")
        field("Termix").performTextReplacement("x")
        press("Save")
        pressOutside("All settings")
        press("Layout")
        shows("Tree")
    }

    private object NoStore : CockpitLayoutStore {
        override suspend fun read(): CockpitLayoutMode = CockpitLayoutMode.PANELS
        override suspend fun write(mode: CockpitLayoutMode) = Unit
    }

    private companion object {
        const val WIDE = 660

        /** The side column of the glasses, less its padding. */
        const val NARROW = 245
        val PC = TermixHost(id = 3, name = "desk", ip = "192.0.2.20")
    }
}
