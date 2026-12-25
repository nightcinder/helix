package com.onyxlens.helix.ui.stream

import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.core.model.AppDiscovery
import com.onyxlens.helix.core.model.HostApp
import com.onyxlens.helix.core.model.HostAppCatalog
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamFailure
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.stream.PcWaker
import com.onyxlens.helix.core.stream.WakeFailure
import com.onyxlens.helix.core.stream.WakeRefusal
import com.onyxlens.helix.ui.FakeClipboardBridge
import com.onyxlens.helix.ui.FakeMoonlightStreamClient
import com.onyxlens.helix.ui.panels.LocalNetworkLocation
import com.onyxlens.helix.ui.panels.NetworkLocation
import com.onyxlens.helix.ui.parts.HelixMenuHost
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.ConnectException

/** What the launch screen says and what its buttons do. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1200dp-h900dp")
class LaunchScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val desk = TermixHost(id = 3, name = "desk", ip = "192.0.2.20")
    private val nas = TermixHost(id = 2, name = "nas", ip = "192.0.2.30")
    private val desktop = HostApp(1, "Desktop")
    private val game = HostApp(5, "Game")

    private val client = FakeMoonlightStreamClient()
    private val viewModel by lazy { StreamViewModel(client, FakeClipboardBridge()) }
    private val waker = object : PcWaker {
        override val signedIn = MutableStateFlow(true)
        var refusal: WakeRefusal? = null
        var wakes = 0
        override suspend fun wake(host: TermixHost): WakeRefusal? = refusal.also { wakes++ }
        override suspend fun isUp(host: TermixHost): Boolean? = false
    }
    private val location = MutableStateFlow(NetworkLocation.LAN)
    private val opened = mutableListOf<String>()
    private var browserWorks = true
    private var refreshed = 0
    private val woken = mutableListOf<TermixHost>()
    private var hosts by mutableStateOf(
        LaunchHosts(
            hosts = listOf(LaunchHost(desk, HostStatus.ONLINE), LaunchHost(nas, HostStatus.ONLINE)),
            pickHere = true,
            loading = false,
            failed = false,
            onRefresh = { refreshed++ },
            onWake = { woken += it },
            onShowStream = {},
        ),
    )
    private lateinit var view: View

    private fun show(width: Dp = 660.dp, height: Dp = 680.dp, pick: TermixHost? = desk) {
        if (pick != null) viewModel.selectHost(pick)
        val browser = object : UriHandler {
            override fun openUri(uri: String) {
                require(browserWorks) { "no browser" }
                opened += uri
            }
        }
        composeRule.setContent {
            view = LocalView.current
            CompositionLocalProvider(LocalUriHandler provides browser, LocalNetworkLocation provides location) {
                HelixTheme {
                    HelixMenuHost {
                        Box(Modifier.size(width, height)) {
                            StreamScreen(viewModel, launchHosts = { hosts }, controlsInHeader = true)
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun press(text: String) {
        composeRule.onNodeWithText(text).performScrollTo().performClick()
        composeRule.waitForIdle()
    }

    private fun shows(text: String) = composeRule.onNodeWithText(text).assertExists()

    private fun showsNot(text: String) = composeRule.onNodeWithText(text).assertDoesNotExist()

    private fun runs(app: HostApp) {
        client.discovery = { AppDiscovery.Loaded(HostAppCatalog(listOf(desktop, game), currentGame = app.id)) }
    }

    @Test
    fun startOpensTheAppOnThePcThatIsNamed() {
        client.discovery = { AppDiscovery.Loaded(HostAppCatalog(listOf(desktop, game), 0)) }
        show()
        composeRule.onNodeWithContentDescription("App: Desktop").performClick()
        press("Game")
        press("Start")
        assertEquals(desk.ip, client.lastConnectedConfig?.hostIp)
        assertEquals("Game", client.lastConnectedConfig?.appTitle)
    }

    @Test
    fun everythingFitsInTheSmallPanelTheLargeOneAndOnAPhone() {
        var width by mutableStateOf(660.dp)
        var height by mutableStateOf(680.dp)
        viewModel.selectHost(desk)
        composeRule.setContent {
            HelixTheme {
                Box(Modifier.size(width, height)) { StreamScreen(viewModel, launchHosts = { hosts }) }
            }
        }
        for ((w, h) in listOf(660.dp to 680.dp, 1120.dp to 780.dp, 360.dp to 560.dp, 400.dp to 800.dp)) {
            width = w
            height = h
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Start").assertIsDisplayed()
            composeRule.onNodeWithText("nas").assertIsDisplayed()
            composeRule.onNodeWithContentDescription("Stream settings").assertIsDisplayed()
        }
    }

    @Test
    fun theHostRowPicksAnotherPc() {
        show()
        press("nas")
        assertEquals(nas, viewModel.uiState.value.selectedHost)
        press("Start")
        assertEquals(nas.ip, client.lastConnectedConfig?.hostIp)
    }

    @Test
    fun theAppMenuReadsTheListAgain() {
        show()
        val before = client.askedForApps
        client.discovery = { AppDiscovery.Loaded(HostAppCatalog(listOf(desktop, game), 0)) }
        composeRule.onNodeWithContentDescription("App: Desktop").performClick()
        press("Refresh the list")
        assertEquals(before + 1, client.askedForApps)
        shows("Up to date")
        shows("Game")
    }

    @Test
    fun theAppMenuOfASilentPc_saysSoWithoutItsAddress() {
        client.discovery = { throw ConnectException("failed to connect to /${desk.ip}") }
        show()
        composeRule.onNodeWithContentDescription("App: Desktop").performClick()
        composeRule.waitForIdle()
        shows("The PC did not answer.")
        composeRule.onNode(hasText(desk.ip, substring = true)).assertDoesNotExist()
    }

    @Test
    fun anotherAppRuns_resumeOpensThatOne() {
        runs(game)
        show()
        press("Start")
        shows("Game is running on desk")
        assertNull("the question comes first", client.lastConnectedConfig)
        press("Resume Game")
        assertEquals(game.id, client.lastConnectedConfig?.appId)
        assertEquals(false, client.lastConnectedConfig?.replaceRunningApp)
    }

    @Test
    fun anotherAppRuns_closeItOpensTheChosenOne() {
        runs(game)
        show()
        press("Start")
        press("Close it and open Desktop")
        assertEquals(desktop.id, client.lastConnectedConfig?.appId)
        assertEquals(true, client.lastConnectedConfig?.replaceRunningApp)
    }

    @Test
    fun anotherAppRuns_cancelGoesBackAndStartsNothing() {
        runs(game)
        show()
        press("Start")
        press("Cancel")
        shows("Start")
        assertNull(client.lastConnectedConfig)
    }

    @Test
    fun aRefusalBecauseOfAnotherApp_canBeAnsweredAndCancelled() {
        show()
        runs(game)
        client.fail(StreamFailure.REFUSED, "Game is running", hostIp = desk.ip)
        composeRule.waitForIdle()
        shows("Game is running on desk")
        press("Cancel")
        shows("Start")
        showsNot("Game is running on desk")
    }

    @Test
    fun closingTheOtherAppFails_saysWhy_andAsksAgain() {
        runs(game)
        show()
        press("Start")
        press("Close it and open Desktop")
        val asked = client.lastConnectedConfig
        client.fail(StreamFailure.REFUSED, "The PC did not close the app", desk.ip, session = asked)
        composeRule.waitForIdle()
        shows("Game is running on desk")
        shows("desk did not start Desktop")
        shows("The PC did not close the app")
        press("Close it and open Desktop")
        assertEquals(true, client.lastConnectedConfig?.replaceRunningApp)
    }

    @Test
    fun theChosenAppLeftThePc_saysWhich_andTheButtonNamesTheNextOne() {
        client.discovery = { AppDiscovery.Loaded(HostAppCatalog(listOf(desktop, game), 0)) }
        show()
        viewModel.selectApp(game)
        composeRule.waitForIdle()
        press("Start")
        assertEquals(game.id, client.lastConnectedConfig?.appId)
        client.discovery = { AppDiscovery.Loaded(HostAppCatalog(listOf(desktop), 0)) }
        val asked = client.lastConnectedConfig
        client.fail(StreamFailure.REFUSED, "Game is not on the PC any more.", desk.ip, session = asked)
        composeRule.waitForIdle()
        shows("desk did not start Game")
        press("Open Desktop")
        assertEquals(desktop.id, client.lastConnectedConfig?.appId)
    }

    @Test
    fun aPcWithoutApps_isReadAgain_andTheOldErrorDoesNotComeBack() {
        client.discovery = { AppDiscovery.Loaded(HostAppCatalog(listOf(desktop), 0)) }
        show()
        press("Start")
        client.discovery = { AppDiscovery.Loaded(HostAppCatalog(emptyList(), 0)) }
        client.fail(StreamFailure.REFUSED, "Host has no apps to stream", hostIp = desk.ip)
        composeRule.waitForIdle()
        shows("desk lists no apps")

        client.discovery = { AppDiscovery.Loaded(HostAppCatalog(listOf(desktop), 0)) }
        press("Try again")
        shows("Start")
        showsNot("Host has no apps to stream")
    }

    @Test
    fun connecting_canBeCancelled() {
        show()
        client._state.value =
            StreamConnectionState(StreamConnectionStatus.Connecting, targetHostIp = desk.ip, stage = "Checking pairing")
        composeRule.waitForIdle()
        shows("Checking pairing")
        press("Cancel")
        assertEquals(1, client.disconnects)
        shows("Start")
    }

    @Test
    fun pairing_showsThePinToType() {
        show()
        client._state.value =
            StreamConnectionState(StreamConnectionStatus.Pairing, targetHostIp = desk.ip, pairingPin = "4821")
        composeRule.waitForIdle()
        shows("Type this PIN on desk")
        shows("4821")
    }

    @Test
    fun noAnswer_saysThePcMayBeAsleepAndOffersToWakeIt() {
        hosts = hosts.copy(hosts = listOf(LaunchHost(desk, HostStatus.OFFLINE, canWake = true)))
        show()
        client.fail(StreamFailure.NO_ANSWER, "failed to connect to /192.0.2.20", hostIp = desk.ip)
        composeRule.waitForIdle()
        shows("desk did not respond")
        shows("It may be asleep or off the network.")
        press("Wake it")
        assertEquals(listOf(desk), woken)
        press("Retry")
        assertEquals(desk.ip, client.lastConnectedConfig?.hostIp)
    }

    @Test
    fun aPcThatIsOff_isWokenByTheOneButton() {
        hosts = hosts.copy(hosts = listOf(LaunchHost(desk, HostStatus.SLEEPING, canWake = true)))
        show()
        shows("Asleep")
        showsNot("Start")
        press("Wake and start")
        assertEquals(listOf(desk), woken)
        assertNull("nothing is started before it is up", client.lastConnectedConfig)
    }

    @Test
    fun aWaitCanBeCancelled_andAFailedWakeTriedAgain() {
        client.takesStreams = { awaitCancellation() }
        hosts = hosts.copy(onWake = { viewModel.wakeAndStart(it, waker) })
        show()
        composeRule.runOnIdle { viewModel.wakeAndStart(desk, waker) }
        composeRule.waitForIdle()
        shows("Waking desk")
        assertTrue("the screen stays on during the wait", view.keepScreenOn)
        press("Cancel")
        shows("Start")

        waker.refusal = WakeRefusal(WakeFailure.NO_DEVICE)
        composeRule.runOnIdle { viewModel.wakeAndStart(desk, waker) }
        composeRule.waitForIdle()
        shows("Termix cannot wake desk")
        val before = waker.wakes
        press("Try again")
        assertEquals(before + 1, waker.wakes)
        press("Not now")
        shows("Start")
    }

    /** Termix cannot wake it, and it only looks down: it takes streams all the same. */
    @Test
    fun aWakeThatFailed_leavesAPlainStart() {
        show()
        for (failure in WakeFailure.entries) {
            waker.refusal = WakeRefusal(failure)
            composeRule.runOnIdle { viewModel.wakeAndStart(desk, waker) }
            composeRule.waitForIdle()
            val before = client.connects
            press("Start without waking")
            assertEquals("$failure", before + 1, client.connects)
            assertEquals(desk.ip, client.lastConnectedConfig?.hostIp)
            composeRule.runOnIdle { viewModel.disconnect() }
            composeRule.waitForIdle()
        }
    }

    @Test
    fun tailscaleSignIn_opensThePageAndThenStartsAgain() {
        val url = "https://login.example.com/a/1"
        show()
        client.fail(StreamFailure.TAILSCALE_SIGN_IN, "Sign in", hostIp = desk.ip, loginUrl = url)
        composeRule.waitForIdle()
        shows("Tailscale needs you")
        press("Open sign-in")
        assertEquals(listOf(url), opened)
        shows("Open sign-in")
        press("Start again")
        assertEquals(1, client.connects)
    }

    @Test
    fun tailscaleSignIn_doneSomewhereElse_startsAgainWithoutOpeningThePage() {
        show()
        client.fail(
            StreamFailure.TAILSCALE_SIGN_IN,
            "Sign in",
            hostIp = desk.ip,
            loginUrl = "https://login.example.com/a/1",
        )
        composeRule.waitForIdle()
        press("Start again")
        assertEquals(1, client.connects)
        assertTrue(opened.isEmpty())
    }

    @Test
    fun tailscaleSignIn_notDoneYet_opensTheNewPageAfterAnotherStart() {
        show()
        for (page in listOf("https://login.example.com/a/1", "https://login.example.com/a/2")) {
            client.fail(StreamFailure.TAILSCALE_SIGN_IN, "Sign in", hostIp = desk.ip, loginUrl = page)
            composeRule.waitForIdle()
            press("Open sign-in")
            assertEquals(page, opened.last())
        }
    }

    @Test
    fun tailscaleSignIn_withoutABrowserSaysWhereToGo() {
        browserWorks = false
        val url = "https://login.example.com/a/1"
        show()
        client.fail(StreamFailure.TAILSCALE_SIGN_IN, "Sign in", hostIp = desk.ip, loginUrl = url)
        composeRule.waitForIdle()
        press("Open sign-in")
        composeRule.onNodeWithText(url, substring = true).assertExists()
        shows("Start again")
        press("Not now")
        shows("Start")
    }

    @Test
    fun awayFromHome_aPcIsOnlyRefusedOnThePathThroughTailscale() {
        client.refusalAwayFromHome = { ip -> "Only desk can stream away from home.".takeIf { ip == nas.ip } }
        client.discovery = { AppDiscovery.Loaded(HostAppCatalog(listOf(desktop), 0)) }
        location.value = NetworkLocation.WAN
        show(pick = nas)
        showsNot("Only desk can stream away from home.")
        composeRule.runOnIdle { viewModel.setTransportMode(StreamTransportMode.TAILNET) }
        composeRule.waitForIdle()
        shows("Only desk can stream away from home.")
        press("desk")
        shows("Away from home, through Tailscale")
    }

    @Test
    fun aLayoutThatPicksElsewhere_offersNoOtherPcsButTheSameStatusAndWake() {
        hosts = hosts.copy(
            hosts = listOf(LaunchHost(desk, HostStatus.SLEEPING, canWake = true), LaunchHost(nas, HostStatus.ONLINE)),
            pickHere = false,
        )
        show()
        shows("Asleep")
        showsNot("nas")
        client.fail(StreamFailure.NO_ANSWER, "timeout", hostIp = desk.ip)
        composeRule.waitForIdle()
        showsNot("nas")
        press("Wake it")
        assertEquals(listOf(desk), woken)
    }

    @Test
    fun theClientLearnsWhetherTheDeviceIsAtHome() {
        show()
        assertEquals(true, runBlocking { client.atHome?.invoke() })
        location.value = NetworkLocation.WAN
        assertEquals(false, runBlocking { client.atHome?.invoke() })
    }

    @Test
    fun withoutAPc_theListCanBeReadAgain() {
        hosts = hosts.copy(hosts = emptyList(), failed = true)
        show(pick = null)
        shows("No PCs to stream from")
        shows("Termix did not send its list.")
        press("Refresh")
        assertEquals(1, refreshed)
    }

    @Test
    fun theSettingsAreAPageInsideThePanelAndBackReturns() {
        show()
        composeRule.onNodeWithContentDescription("Stream settings").performClick()
        composeRule.waitForIdle()
        // A picker tells its name as a description, not as a text.
        composeRule.onNodeWithContentDescription("Resolution").performScrollTo().assertIsDisplayed()
        for (setting in listOf("Codec", "Path", "Clipboard auto-sync", "Forget pairing with desk")) {
            composeRule.onNodeWithText(setting).performScrollTo().assertIsDisplayed()
        }
        composeRule.onAllNodes(isRoot()).assertCountEquals(1)
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.waitForIdle()
        shows("Start")
        composeRule.onNodeWithContentDescription("Resolution").assertDoesNotExist()
        showsNot("Codec")
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun enterOnAKeyboardStarts() {
        show()
        composeRule.onRoot().performKeyInput { pressKey(Key.Enter) }
        composeRule.waitForIdle()
        assertEquals(1, client.connects)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun enterStartsAfterTheSettingsWereOpenToo() {
        show()
        composeRule.onNodeWithContentDescription("Stream settings").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.waitForIdle()
        composeRule.onRoot().performKeyInput { pressKey(Key.Enter) }
        composeRule.waitForIdle()
        assertEquals(1, client.connects)
    }

    @Test
    fun aStreamThatComesBack_countsItsTriesAndCanBeStopped() {
        show()
        client._state.value =
            StreamConnectionState(StreamConnectionStatus.Reconnecting, targetHostIp = desk.ip, reconnectTry = 2)
        composeRule.waitForIdle()
        shows("Reconnecting to desk")
        shows("The picture stopped. Try 2 of 5.")
        val before = client.disconnects
        press("Stop")
        assertEquals(before + 1, client.disconnects)
        shows("Start")
    }

    @Test
    fun theScreenStaysOnFromStartUntilTheStreamEnds() {
        show()
        assertFalse(view.keepScreenOn)
        for (status in listOf(StreamConnectionStatus.Connecting, StreamConnectionStatus.Reconnecting)) {
            client._state.value = StreamConnectionState(status, targetHostIp = desk.ip)
            composeRule.waitForIdle()
            assertTrue(status.name, view.keepScreenOn)
        }
        client._state.value = StreamConnectionState(
            StreamConnectionStatus.Connected,
            activeTransport = StreamTransportMode.DIRECT_UDP,
            targetHostIp = desk.ip,
        )
        composeRule.waitForIdle()
        assertTrue(view.keepScreenOn)
        client._state.value = StreamConnectionState()
        composeRule.waitForIdle()
        assertFalse(view.keepScreenOn)
    }
}
