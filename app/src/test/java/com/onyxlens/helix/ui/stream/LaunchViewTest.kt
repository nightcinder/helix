package com.onyxlens.helix.ui.stream

import com.onyxlens.helix.core.model.HostApp
import com.onyxlens.helix.core.model.HostAppCatalog
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamFailure
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.stream.WakeFailure
import com.onyxlens.helix.ui.state.AppListStatus
import com.onyxlens.helix.ui.state.AppPickerState
import com.onyxlens.helix.ui.state.StreamViewportState
import com.onyxlens.helix.ui.state.WakeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which of its states the launch screen shows, and with which words. */
class LaunchViewTest {

    private val desk = TermixHost(id = 3, name = "desk", ip = "192.0.2.20")
    private val nas = TermixHost(id = 2, name = "nas", ip = "192.0.2.30")
    private val desktop = HostApp(1, "Desktop")
    private val game = HostApp(5, "Game")

    private fun hosts(
        status: HostStatus = HostStatus.ONLINE,
        canWake: Boolean = false,
        loading: Boolean = false,
        failed: Boolean = false,
        pickHere: Boolean = true,
    ) = LaunchHosts(
        hosts = listOf(LaunchHost(desk, status, canWake), LaunchHost(nas, HostStatus.ONLINE)),
        pickHere = pickHere,
        loading = loading,
        failed = failed,
        onRefresh = {},
        onWake = {},
        onShowStream = {},
    )

    private fun picked(
        state: StreamConnectionState = StreamConnectionState(),
        apps: AppPickerState = AppPickerState(),
        awayRefusal: String? = null,
        path: StreamTransportMode = StreamTransportMode.AUTO,
    ) = StreamViewportState(
        streamState = state,
        config = StreamConfig(hostIp = desk.ip, appId = 1, appTitle = "Desktop", transportMode = path),
        selectedHost = desk,
        appPicker = apps,
        awayRefusal = awayRefusal,
    )

    private fun error(
        failure: StreamFailure?,
        message: String = "raw text",
        ip: String = desk.ip,
        login: String? = null,
    ) = StreamConnectionState(
        status = StreamConnectionStatus.Error,
        targetHostIp = ip,
        session = StreamConfig(hostIp = ip, appTitle = "Desktop"),
        errorMessage = message,
        failure = failure,
        loginUrl = login,
    )

    private fun view(
        ui: StreamViewportState,
        hosts: LaunchHosts = hosts(),
        asked: Boolean = false,
        away: Boolean = false,
    ) = launchView(ui, hosts, askedAboutApp = asked, away = away)

    private fun failure(ui: StreamViewportState, hosts: LaunchHosts = hosts()) =
        (view(ui, hosts) as LaunchView.Failed).copy

    private fun hint(view: LaunchView) = (view as LaunchView.Ready).hint

    @Test
    fun withoutAnyPc_itSaysWhetherTheListIsLoadingFailedOrEmpty() {
        val nobody = StreamViewportState(config = StreamConfig(hostIp = ""))
        val none = hosts().copy(hosts = emptyList())
        assertEquals(LaunchView.NoHosts(loading = false, failed = false), view(nobody, none))
        assertEquals(LaunchView.NoHosts(loading = true, failed = false), view(nobody, none.copy(loading = true)))
        assertEquals(LaunchView.NoHosts(loading = false, failed = true), view(nobody, none.copy(failed = true)))
        assertEquals(LaunchView.ChooseHost, view(nobody))
        assertEquals("a layout that picks elsewhere", LaunchView.ChooseHost, view(nobody, hosts(pickHere = false)))
    }

    @Test
    fun thePcAtTheConfiguredAddress_isShownUnderItsName() {
        val configured = StreamViewportState(config = StreamConfig(hostIp = desk.ip))
        assertEquals(desk, launchHost(configured, hosts())?.host)
        assertNull(launchHost(StreamViewportState(config = StreamConfig(hostIp = "")), hosts()))
    }

    @Test
    fun aPcThatIsOff_saysSoAndCanStillBeStarted() {
        fun ready(status: HostStatus, canWake: Boolean) =
            view(picked(), hosts(status, canWake)) as LaunchView.Ready
        assertEquals(LaunchView.Ready("Asleep", wakeFirst = true), ready(HostStatus.SLEEPING, true))
        assertEquals(LaunchView.Ready("Off or asleep", wakeFirst = true), ready(HostStatus.OFFLINE, true))
        for (status in listOf(HostStatus.SLEEPING, HostStatus.OFFLINE)) {
            val noWay = ready(status, false)
            assertEquals("Off or asleep. Helix has no way to wake it.", noWay.hint)
            assertFalse(noWay.wakeFirst)
        }
        assertFalse(ready(HostStatus.UNKNOWN, true).wakeFirst)
        assertFalse(ready(HostStatus.ONLINE, true).wakeFirst)
        assertNull(hint(view(picked())))
    }

    @Test
    fun aRefusalIsOnlySaidBeforehand_whereNoOtherWayIsTried() {
        val refusal = "Only desk can stream away from home."
        for (away in listOf(true, false)) {
            val forced = picked(awayRefusal = refusal, path = StreamTransportMode.TAILNET)
            assertEquals("Start always takes this path", refusal, hint(view(forced, away = away)))
            for (path in listOf(StreamTransportMode.AUTO, StreamTransportMode.DIRECT_UDP)) {
                val ui = picked(awayRefusal = refusal, path = path)
                assertNull("the direct way may be open", hint(view(ui, away = away)))
            }
        }
    }

    @Test
    fun aSleepingPc_isOnlyLeftAsleepWhereNoStreamCanReachIt() {
        fun ready(path: StreamTransportMode) = view(
            picked(awayRefusal = "Only nas can stream away from home.", path = path),
            hosts(HostStatus.SLEEPING, canWake = true),
            away = true,
        ) as LaunchView.Ready
        assertTrue(ready(StreamTransportMode.AUTO).wakeFirst)
        assertTrue(ready(StreamTransportMode.DIRECT_UDP).wakeFirst)
        assertFalse(ready(StreamTransportMode.TAILNET).wakeFirst)
    }

    @Test
    fun aRefusalThatAStartEndedIn_isShown() {
        val refusal = "Only nas can stream away from home."
        val copy = failure(picked(error(StreamFailure.AWAY_FROM_HOME, refusal), awayRefusal = refusal))
        assertEquals("desk cannot stream from here", copy.title)
        assertEquals(refusal, copy.detail)
    }

    @Test
    fun awayFromHome_itSaysHowTheStreamGetsThere() {
        assertEquals("Away from home, through Tailscale if needed", hint(view(picked(), away = true)))
        val forced = picked(path = StreamTransportMode.TAILNET)
        assertEquals("Away from home, through Tailscale", hint(view(forced, away = true)))
        assertNull(hint(view(picked(path = StreamTransportMode.DIRECT_UDP), away = true)))
        assertNull(hint(view(picked())))
    }

    @Test
    fun awayFromHome_theHintsAboutThePcAreNotHidden() {
        fun away(status: AppListStatus) =
            hint(view(picked(apps = AppPickerState(status), awayRefusal = "Only nas can stream."), away = true))
        assertEquals("Not paired yet. Start shows a PIN to type on desk.", away(AppListStatus.Unpaired))
        assertEquals("desk did not send its app list. Start opens Desktop.", away(AppListStatus.Error))
    }

    @Test
    fun whatTermixSaysNow_countsAndNotWhatItSaidWhenThePcWasPicked() {
        val atThePick = picked().copy(selectedHost = desk.copy(name = "old name", status = HostStatus.OFFLINE))
        for (pickHere in listOf(true, false)) {
            val now = hosts(HostStatus.ONLINE, pickHere = pickHere)
            assertNull(hint(view(atThePick, now)))
            assertEquals("desk", launchHost(atThePick, now)?.host?.displayName)
            assertEquals("Off or asleep", hint(view(picked(), hosts(HostStatus.OFFLINE, true, pickHere = pickHere))))
        }
    }

    @Test
    fun aPcThatIsNotInTheList_keepsItsErrorAndNobodyKnowsItsStatus() {
        val offAtThePick = picked().copy(selectedHost = desk.copy(status = HostStatus.OFFLINE))
        val none = hosts().copy(hosts = emptyList())
        for (list in listOf(none, none.copy(loading = true), none.copy(failed = true))) {
            assertNull(hint(view(offAtThePick, list)))
            val copy = failure(offAtThePick.copy(streamState = error(StreamFailure.NO_ANSWER)), list)
            assertEquals("desk did not respond", copy.title)
            assertFalse(copy.offerWake)
        }
    }

    @Test
    fun onlyALayoutThatPicksHere_offersTheOtherPcs() {
        assertEquals(listOf(desk, nas), hosts().choices.map { it.host })
        assertTrue(hosts(pickHere = false).choices.isEmpty())
    }

    @Test
    fun hostStateLabel_matchesTheWordsUsedEverywhere() {
        assertNull(hostStateLabel(HostStatus.ONLINE))
        assertEquals("Asleep", hostStateLabel(HostStatus.SLEEPING))
        assertEquals("Offline", hostStateLabel(HostStatus.OFFLINE))
        assertEquals("Unknown", hostStateLabel(HostStatus.UNKNOWN))
        assertEquals("Degraded", hostStateLabel(HostStatus.DEGRADED))
    }

    @Test
    fun aPcThatSaidSomething_isNotCalledSilent() {
        val copy = failure(picked(error(StreamFailure.REFUSED, "The PC did not accept the secure connection.")))
        assertEquals("desk did not start Desktop", copy.title)
        assertEquals("The PC did not accept the secure connection.", copy.detail)
    }

    /** The refusal reads the list again, and that chooses another app. */
    @Test
    fun anAppThatLeftThePc_isTheOneThatDidNotStart() {
        val steam = error(StreamFailure.REFUSED, "Steam is not on the PC any more.")
            .copy(session = StreamConfig(hostIp = desk.ip, appTitle = "Steam"))
        val copy = failure(picked(steam))
        assertEquals("desk did not start Steam", copy.title)
        assertEquals("Steam is not on the PC any more.", copy.detail)
        assertEquals("the button says what it opens", "Open Desktop", copy.retry)
        assertEquals("Try again", failure(picked(error(StreamFailure.REFUSED))).retry)
        assertEquals("desk did not start the stream", failure(picked(steam.copy(session = null))).title)
    }

    @Test
    fun theAppListNeverBlocksStart_unlessItIsKnownToBeEmpty() {
        val unreadable = AppPickerState(AppListStatus.Error, message = "timeout")
        assertEquals("desk did not send its app list. Start opens Desktop.", hint(view(picked(apps = unreadable))))
        assertNull(hint(view(picked(apps = AppPickerState(AppListStatus.Loading)))))

        val empty = AppPickerState(AppListStatus.Loaded, HostAppCatalog(emptyList(), 0))
        assertEquals(LaunchView.NoApps(loading = false), view(picked(apps = empty)))
        assertEquals(LaunchView.NoApps(loading = true), view(picked(apps = empty.copy(status = AppListStatus.Loading))))
        assertTrue(view(picked(apps = empty.copy(status = AppListStatus.Error))) is LaunchView.Ready)

        // Only this screen can read the list again, so it also comes before the error of a start that failed.
        val refused = error(StreamFailure.REFUSED, "Host has no apps to stream")
        assertEquals(LaunchView.NoApps(loading = false), view(picked(refused, empty)))
        assertTrue(view(picked(refused, empty.copy(status = AppListStatus.Error))) is LaunchView.Failed)
    }

    @Test
    fun anotherRunningApp_isAskedAboutAfterStart() {
        val running = AppPickerState(AppListStatus.Loaded, HostAppCatalog(listOf(desktop, game), currentGame = 5))
        assertTrue(view(picked(apps = running)) is LaunchView.Ready)
        assertEquals(LaunchView.AppRunning("Game"), view(picked(apps = running), asked = true))

        val unlisted = running.copy(catalog = HostAppCatalog(listOf(desktop), currentGame = 9))
        assertEquals(LaunchView.AppRunning(null), view(picked(apps = unlisted), asked = true))
        val same = running.copy(catalog = HostAppCatalog(listOf(desktop, game), currentGame = 1))
        assertTrue(view(picked(apps = same), asked = true) is LaunchView.Ready)
    }

    @Test
    fun aRefusal_becomesTheQuestionOnceTheListShowsWhichAppRuns() {
        val refused = error(StreamFailure.REFUSED, "Game is running")
        assertEquals("desk did not start Desktop", failure(picked(refused)).title)
        assertEquals("Game is running", failure(picked(refused)).detail)
        val running = AppPickerState(AppListStatus.Loaded, HostAppCatalog(listOf(desktop, game), currentGame = 5))
        val asked = view(picked(refused, running)) as LaunchView.AppRunning
        assertEquals("Game", asked.title)
        assertEquals("the failure is still told", "Game is running", asked.failed?.detail)

        for (status in listOf(AppListStatus.Error, AppListStatus.Loading)) {
            val old = running.copy(status = status)
            assertEquals("an old list: $status", "Game is running", failure(picked(refused, old)).detail)
        }
    }

    @Test
    fun noAnswer_speaksOfThePcAndNeverOfTailscale() {
        val copy = failure(picked(error(StreamFailure.NO_ANSWER, "failed to connect")), hosts(HostStatus.OFFLINE, true))
        assertEquals("desk did not respond", copy.title)
        assertEquals("It may be asleep or off the network.", copy.detail)
        assertNull("the raw error stays in the log", copy.technical)
        assertTrue(copy.offerWake)

        val on = failure(picked(error(StreamFailure.NO_ANSWER)))
        assertEquals("Termix says it is on. Check that Sunshine or Vibepollo is running.", on.detail)
        assertFalse(on.offerWake)
    }

    @Test
    fun everyFailure_hasWordsOfItsOwn() {
        val copies = StreamFailure.entries.map { failureCopy(error(it), "desk", "Desktop", null) }
        copies.forEach { assertTrue(it.toString(), it.title.isNotBlank() && it.detail.isNotBlank()) }
        // Both Tailscale failures read the same without a page to sign in on.
        assertEquals(StreamFailure.entries.size - 1, copies.map { it.title }.toSet().size)
        assertEquals("Pair again", failureCopy(error(StreamFailure.NOT_PAIRED), "desk", "Desktop", null).retry)
        assertEquals("raw text", failureCopy(error(null), "desk", "Desktop", null).technical)
    }

    @Test
    fun tailscaleNeedsASignIn_onlyWithAPageToSignInOn() {
        val url = "https://login.example.com/a/1"
        assertEquals(LaunchView.SignIn(url), view(picked(error(StreamFailure.TAILSCALE_SIGN_IN, login = url))))
        assertTrue(view(picked(error(StreamFailure.TAILSCALE_SIGN_IN))) is LaunchView.Failed)
    }

    @Test
    fun theErrorOfAnotherPc_isNotShownForThisOne() {
        assertTrue(view(picked(error(StreamFailure.NO_ANSWER, ip = nas.ip))) is LaunchView.Ready)
    }

    @Test
    fun aSessionIsShownUnderTheNameOfItsOwnPc() {
        fun during(status: StreamConnectionStatus, ip: String) = picked(
            StreamConnectionState(status, targetHostIp = ip, stage = "Checking pairing", pairingPin = "4821"),
        )

        val connecting = during(StreamConnectionStatus.Connecting, nas.ip)
        assertEquals(LaunchView.Connecting("Checking pairing"), view(connecting))
        assertEquals("nas", sessionHostName(connecting, hosts()))
        assertEquals("desk", sessionHostName(during(StreamConnectionStatus.Connecting, desk.ip), hosts()))
        assertEquals("192.0.2.99", sessionHostName(during(StreamConnectionStatus.Connecting, "192.0.2.99"), hosts()))
        val named = StreamConnectionState(
            StreamConnectionStatus.Connecting,
            targetHostIp = "192.0.2.99",
            session = StreamConfig(hostIp = "192.0.2.99", hostName = "attic"),
        )
        assertEquals("not in Termix any more", "attic", sessionHostName(picked(named), hosts()))
        assertEquals(LaunchView.Pairing("4821"), view(during(StreamConnectionStatus.Pairing, desk.ip)))
    }

    @Test
    fun aStreamTheHostEnded_isSaidUnderStart() {
        val ended = StreamConnectionState(targetHostIp = desk.ip, errorMessage = "The host ended the stream")
        assertEquals("The host ended the stream", hint(view(picked(ended))))
    }

    @Test
    fun anUnpairedPc_saysWhatStartWillDo() {
        val unpaired = AppPickerState(AppListStatus.Unpaired)
        assertEquals("Not paired yet. Start shows a PIN to type on desk.", hint(view(picked(apps = unpaired))))
    }

    @Test
    fun aStreamThatComesBack_countsItsTries() {
        val dropped = StreamConnectionState(
            StreamConnectionStatus.Reconnecting,
            targetHostIp = desk.ip,
            reconnectTry = 2,
        )
        assertEquals(LaunchView.Reconnecting(2), view(picked(dropped)))
    }

    @Test
    fun aWait_saysWhatIsKnownAndEndsInAPinWhenThePcAsksForOne() {
        fun waiting(wake: WakeState.Waiting) =
            view(picked(error(StreamFailure.NO_ANSWER)).copy(wake = wake)) as LaunchView.Waking
        val wake = WakeState.Waiting(desk, progress = 0.5f)
        assertEquals(LaunchView.Waking("Waking desk", "It can take up to two minutes.", 0.5f), waiting(wake))
        assertEquals("It is up. Starting video", waiting(wake.copy(starting = true)).detail)
        assertTrue(waiting(wake.copy(seenUp = true)).detail.startsWith("Termix says it is on."))
        assertTrue(waiting(wake.copy(seenUp = null)).detail.startsWith("Termix does not answer."))

        val pairing = StreamConnectionState(StreamConnectionStatus.Pairing, targetHostIp = desk.ip, pairingPin = "4821")
        assertEquals(LaunchView.Pairing("4821"), view(picked(pairing).copy(wake = wake.copy(starting = true))))
    }

    @Test
    fun aWakeThatFailed_doesNotHideAStreamThatStarts() {
        val failed = WakeState.Failed(desk, WakeFailure.DID_NOT_WAKE)
        val connecting = StreamConnectionState(StreamConnectionStatus.Connecting, targetHostIp = nas.ip)
        assertEquals(LaunchView.Connecting(null), view(picked(connecting).copy(wake = failed)))
        assertTrue(view(picked().copy(wake = failed)) is LaunchView.NotAwake)
    }

    @Test
    fun everyWakeThatEndsWithoutAStream_hasWordsOfItsOwn() {
        val views = WakeFailure.entries.map { failure ->
            wakeView(WakeState.Failed(desk, failure, "Termix's words")) as LaunchView.NotAwake
        }
        assertEquals(views.size, views.map { it.title to it.detail }.toSet().size)
        assertEquals(
            LaunchView.NotAwake("Termix did not wake desk", "Termix's words"),
            wakeView(WakeState.Failed(desk, WakeFailure.REFUSED, "Termix's words")),
        )
    }

    @Test
    fun theListIsCalledUpToDate_onlyAfterItWasReadAgain() {
        assertEquals("Refresh the list", refreshLabel(AppListStatus.Loaded, refreshed = false))
        assertEquals("Refreshing", refreshLabel(AppListStatus.Loading, refreshed = true))
        assertEquals("Up to date", refreshLabel(AppListStatus.Loaded, refreshed = true))
        assertEquals("Refresh the list", refreshLabel(AppListStatus.Error, refreshed = true))
    }
}
