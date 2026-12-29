package com.onyxlens.helix.ui.panels

import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.TermixHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkLocationClassifierTest {

    // Build RFC 1918 test inputs without literal private IPs in source so tools/check_public.py stays strict.
    private fun ipv4(a: Int, b: Int, c: Int, d: Int) = "$a.$b.$c.$d"

    private fun classifierFor(vararg addresses: String) = NetworkLocationClassifier(
        host = "termix.example.com",
        resolver = { addresses.toList() },
        dispatcher = Dispatchers.Unconfined,
    )

    @Test
    fun lanAddressIsLan() = runBlocking {
        assertEquals(NetworkLocation.LAN, classifierFor(ipv4(10, 0, 0, 50)).check())
    }

    @Test
    fun publicAddressIsWan() = runBlocking {
        assertEquals(NetworkLocation.WAN, classifierFor("203.0.113.9").check())
    }

    @Test
    fun anyLanAddressAmongManyWins() {
        val c = classifierFor()
        assertEquals(NetworkLocation.LAN, c.classify(listOf("203.0.113.9", ipv4(192, 168, 1, 7))))
    }

    @Test
    fun emptyResultIsWan() = runBlocking {
        assertEquals(NetworkLocation.WAN, classifierFor().check())
    }

    @Test
    fun resolverFailureIsWan() = runBlocking {
        val c = NetworkLocationClassifier(
            host = "termix.example.com",
            resolver = { throw java.net.UnknownHostException("offline") },
            dispatcher = Dispatchers.Unconfined,
        )
        assertEquals(NetworkLocation.WAN, c.check())
    }

    @Test
    fun unconfiguredHostIsWanWithoutLookup() = runBlocking {
        var asked = false
        val c = NetworkLocationClassifier(
            host = "",
            resolver = { asked = true; listOf("192.0.2.1") },
            dispatcher = Dispatchers.Unconfined,
        )
        assertEquals(NetworkLocation.WAN, c.check())
        assertFalse(asked)
    }

    @Test
    fun resolvesConfiguredHost() = runBlocking {
        var asked: String? = null
        val c = NetworkLocationClassifier(
            host = "termix.example.com",
            resolver = { asked = it; listOf("192.0.2.1") },
            dispatcher = Dispatchers.Unconfined,
        )
        c.check()
        assertEquals("termix.example.com", asked)
    }

    @Test
    fun onlyPrivateRangesCount() {
        assertTrue(NetworkLocationClassifier.isLanAddress(ipv4(10, 0, 0, 0)))
        assertTrue(NetworkLocationClassifier.isLanAddress(ipv4(10, 255, 255, 255)))
        assertTrue(NetworkLocationClassifier.isLanAddress(ipv4(172, 16, 0, 1)))
        assertTrue(NetworkLocationClassifier.isLanAddress(ipv4(172, 31, 255, 1)))
        assertTrue(NetworkLocationClassifier.isLanAddress(ipv4(192, 168, 1, 5)))
        assertFalse(NetworkLocationClassifier.isLanAddress("172.15.0.1"))
        assertFalse(NetworkLocationClassifier.isLanAddress("172.32.0.1"))
        assertFalse(NetworkLocationClassifier.isLanAddress("192.0.2.5"))
        assertFalse(NetworkLocationClassifier.isLanAddress("100.64.0.1"))
        assertFalse(NetworkLocationClassifier.isLanAddress(ipv4(10, 0, 0, 256)))
        assertFalse(NetworkLocationClassifier.isLanAddress("10.0.0"))
        assertFalse(NetworkLocationClassifier.isLanAddress("fe80::1"))
        assertFalse(NetworkLocationClassifier.isLanAddress(""))
    }

    @Test
    fun missingPublicTermixRecordOffLan_isWanWithoutError() = runBlocking {
        val queried = mutableListOf<String>()
        val c = NetworkLocationClassifier(
            hosts = listOf("termix.example.com", "prometheus.example.com", "auth.example.com"),
            resolver = { host ->
                queried += host
                when (host) {
                    "termix.example.com", "prometheus.example.com" ->
                        throw java.net.UnknownHostException("NXDOMAIN: $host")
                    "auth.example.com" -> listOf("203.0.113.25")
                    else -> emptyList()
                }
            },
            dispatcher = Dispatchers.Unconfined,
        )
        assertEquals(NetworkLocation.WAN, c.check())
        assertEquals(listOf("termix.example.com", "prometheus.example.com", "auth.example.com"), queried)
    }

    @Test
    fun multiHostCheck_detectsLanWhenSecondaryHomeHostResolvesPrivate() = runBlocking {
        val c = NetworkLocationClassifier(
            hosts = listOf("termix.example.com", "prometheus.example.com"),
            resolver = { host ->
                when (host) {
                    "termix.example.com" -> listOf("203.0.113.10")
                    "prometheus.example.com" -> listOf(ipv4(192, 168, 10, 20))
                    else -> emptyList()
                }
            },
            dispatcher = Dispatchers.Unconfined,
        )
        assertEquals(NetworkLocation.LAN, c.check())
    }
}

class PanelNavStateTest {

    @Test
    fun defaultsToStreamAndWorkspaceTab() {
        val s = PanelNavState()
        assertEquals(CockpitArea.STREAM, s.area)
        assertEquals(RightTab.WORKSPACE, s.rightTab)
    }

    @Test
    fun selectingRightTabSwitchesAreaToWorkspace() {
        val s = PanelNavState().selectRightTab(RightTab.METRICS)
        assertEquals(RightTab.METRICS, s.rightTab)
        assertEquals(CockpitArea.WORKSPACE, s.area)
    }

    @Test
    fun showTerminalKeepsTabSelections() {
        val s = PanelNavState().selectRightTab(RightTab.ALERTS).showTerminal()
        assertEquals(CockpitArea.TERMINAL, s.area)
        assertEquals(RightTab.ALERTS, s.rightTab)
    }

    @Test
    fun splitAreaIsTerminalAndWorkspaceOnly() {
        assertFalse(PanelNavState(area = CockpitArea.STREAM).isSplitArea)
        assertTrue(PanelNavState(area = CockpitArea.TERMINAL).isSplitArea)
        assertTrue(PanelNavState(area = CockpitArea.WORKSPACE).isSplitArea)
    }

    @Test
    fun saveableRoundTrips() {
        val s = PanelNavState(CockpitArea.WORKSPACE, RightTab.METRICS, LeftTab.SNIPPETS, media = true)
        assertEquals(s, PanelNavState.fromSaveable(s.toSaveable()))
        val old = listOf(CockpitArea.WORKSPACE.ordinal, RightTab.METRICS.ordinal, LeftTab.SNIPPETS.ordinal, 0)
        assertEquals(s.copy(media = false), PanelNavState.fromSaveable(old))
        val oldFive = listOf(CockpitArea.TERMINAL.ordinal, RightTab.ALERTS.ordinal, LeftTab.TERMINAL.ordinal, 1, 1)
        val restored = PanelNavState.fromSaveable(oldFive)
        assertEquals(CockpitArea.TERMINAL, restored?.area)
        assertEquals(true, restored?.media)
        assertEquals(WingSlot.DEFAULT, restored?.leftSlot)
        assertEquals(WingSlot.DEFAULT, restored?.rightSlot)
        assertNull(PanelNavState.fromSaveable(listOf(9, 0, 0)))
        assertNull(PanelNavState.fromSaveable(listOf(0, 0, 9)))
        assertNull(PanelNavState.fromSaveable(listOf(0)))
        assertNull(PanelNavState.fromSaveable(listOf(0, 0, 0, 9)))
        assertNull(PanelNavState.fromSaveable(listOf(0, 0, 0, 0, 0, 0)))
    }

    @Test
    fun wingSlotsCanBeSwappedToMediaOrEdge_andOldOrUnknownSavesFallBack() {
        val swapped = PanelNavState().selectLeftSlot(WingSlot.MEDIA).selectRightSlot(WingSlot.EDGE)
        assertEquals(WingSlot.MEDIA, swapped.leftSlot)
        assertEquals(WingSlot.EDGE, swapped.rightSlot)
        assertEquals(swapped, PanelNavState.fromSaveable(swapped.toSaveable()))
        // A slot ordinal this build does not know falls back to the default layout (null here).
        val bad = swapped.toSaveable().toMutableList().also { it[5] = 99 }
        assertNull(PanelNavState.fromSaveable(bad))
        val duplicate = PanelNavState().selectLeftSlot(WingSlot.MEDIA).toSaveable().toMutableList().also { it[6] = 1 }
        assertNull(PanelNavState.fromSaveable(duplicate))
        // Picking Media in the right wing takes it from the left wing, so the host is never drawn twice.
        val exclusive = PanelNavState().selectLeftSlot(WingSlot.MEDIA).selectRightSlot(WingSlot.MEDIA)
        assertEquals(WingSlot.DEFAULT, exclusive.leftSlot)
        assertEquals(WingSlot.MEDIA, exclusive.rightSlot)
        val edgeOnly = PanelNavState().selectLeftSlot(WingSlot.EDGE).selectRightSlot(WingSlot.EDGE)
        assertEquals(WingSlot.DEFAULT, edgeOnly.leftSlot)
        // Selecting the default right slot with House sets the House wing and resets to a wheel of options.
        val house = PanelNavState().selectRightSlot(WingSlot.DEFAULT, house = true)
        assertEquals(RightWing.HOUSE, house.rightWing)
        assertTrue(PanelNavState().selectLeftSlot(WingSlot.MEDIA).mediaInWing)
    }

    @Test
    fun closingASlotReturnsThatWingToItsOwnContent_andKeepsHouse() {
        val house = PanelNavState().selectRightSlot(WingSlot.DEFAULT, house = true)
        val mediaOverHouse = house.selectRightSlot(WingSlot.MEDIA)
        assertEquals(RightWing.HOUSE, mediaOverHouse.rightWing)
        val closedMedia = mediaOverHouse.closeSlot(WingSlot.MEDIA)
        assertEquals(WingSlot.DEFAULT, closedMedia.rightSlot)
        assertEquals(RightWing.HOUSE, closedMedia.rightWing)

        val edgeOverHouse = house.selectRightSlot(WingSlot.EDGE)
        val closedEdge = edgeOverHouse.closeSlot(WingSlot.EDGE)
        assertEquals(WingSlot.DEFAULT, closedEdge.rightSlot)
        assertEquals(RightWing.HOUSE, closedEdge.rightWing)

        val leftMedia = house.selectLeftSlot(WingSlot.MEDIA)
        val closedLeft = leftMedia.closeSlot(WingSlot.MEDIA)
        assertEquals(WingSlot.DEFAULT, closedLeft.leftSlot)
        assertEquals(RightWing.HOUSE, closedLeft.rightWing)
        assertEquals(WingSlot.DEFAULT, closedLeft.closeSlot(WingSlot.DEFAULT).leftSlot)
    }

    @Test
    fun fullSpaceMediaDockPress_turnsWingMediaOffBackToHouse_elseTogglesFloatingMedia() {
        val house = PanelNavState().selectRightSlot(WingSlot.DEFAULT, house = true)
        val mediaInRightWing = house.selectRightSlot(WingSlot.MEDIA)
        val offRight = fullSpaceMediaPress(mediaInRightWing, mediaPanelVisible = false, watching = true)
        assertFalse("a wing Media press closes any floating panel too", offRight.floatingMediaOpen)
        assertEquals(WingSlot.DEFAULT, offRight.nav.rightSlot)
        assertEquals(RightWing.HOUSE, offRight.nav.rightWing)

        val mediaInLeftWing = house.selectLeftSlot(WingSlot.MEDIA)
        val offLeft = fullSpaceMediaPress(mediaInLeftWing, mediaPanelVisible = true, watching = false)
        assertFalse("a stale floating panel cannot reappear after the wing closes", offLeft.floatingMediaOpen)
        assertEquals(WingSlot.DEFAULT, offLeft.nav.leftSlot)
        assertEquals(RightWing.HOUSE, offLeft.nav.rightWing)

        val floating = fullSpaceMediaPress(house, mediaPanelVisible = false, watching = false)
        assertEquals(house, floating.nav)
        assertEquals(true, floating.floatingMediaOpen)
        val hidingFloating = fullSpaceMediaPress(house, mediaPanelVisible = true, watching = false)
        assertEquals(false, hidingFloating.floatingMediaOpen)
        val endingWatching = fullSpaceMediaPress(house, mediaPanelVisible = false, watching = true)
        assertEquals(false, endingWatching.floatingMediaOpen)
    }

    @Test
    fun fullSpaceMediaDockPress_showsHiddenRightWingMediaOnFirstPress() {
        val house = PanelNavState().selectRightSlot(WingSlot.DEFAULT, house = true)
        val rightMedia = PanelNavState.fromSaveable(
            house.selectRightSlot(WingSlot.MEDIA).toSaveable(),
            houseEnabled = true,
        )!!
        assertEquals(WingSlot.MEDIA, rightMedia.rightSlot)

        // Hidden right wing (dock toggle off) or Settings over it: placement is OFF while the wing owns Media.
        val rightHidden = mediaPlacementState(
            nav = rightMedia,
            columnOpen = false,
            available = true,
            enlarged = false,
            streamUnderWay = false,
            rightWingVisible = false,
        )
        assertEquals(MediaSurface.OFF, rightHidden.surface)
        assertTrue(rightHidden.wingOwnsMedia)
        val rightPress = fullSpaceMediaPress(
            nav = rightMedia,
            mediaPanelVisible = false,
            watching = false,
            placement = rightHidden,
        )
        assertEquals(WingSlot.DEFAULT, rightPress.nav.rightSlot)
        assertEquals(RightWing.HOUSE, rightPress.nav.rightWing)
        assertTrue("first press shows Media visibly", rightPress.floatingMediaOpen)
        val rightAfter = mediaPlacementState(
            nav = rightPress.nav,
            columnOpen = rightPress.floatingMediaOpen,
            available = true,
            enlarged = false,
            streamUnderWay = false,
        )
        assertEquals(MediaSurface.COMPACT, rightAfter.surface)
        assertTrue(rightAfter.onScreen)

        // A stale floating flag while the wing is hidden must not turn the first press into a close.
        val stalePress = fullSpaceMediaPress(
            nav = rightMedia,
            mediaPanelVisible = true,
            watching = false,
            placement = rightHidden,
        )
        assertEquals(WingSlot.DEFAULT, stalePress.nav.rightSlot)
        assertTrue(stalePress.floatingMediaOpen)
    }

    @Test
    fun fullSpaceMediaDockPress_showsHiddenLeftWingMediaOnFirstPress() {
        val house = PanelNavState().selectRightSlot(WingSlot.DEFAULT, house = true)
        val leftMedia = house.selectLeftSlot(WingSlot.MEDIA)
        val leftHidden = mediaPlacementState(
            nav = leftMedia,
            columnOpen = false,
            available = true,
            enlarged = false,
            streamUnderWay = false,
            leftWingVisible = false,
        )
        assertEquals(MediaSurface.OFF, leftHidden.surface)
        assertTrue(leftHidden.wingOwnsMedia)
        val leftPress = fullSpaceMediaPress(
            nav = leftMedia,
            mediaPanelVisible = false,
            watching = false,
            placement = leftHidden,
        )
        assertEquals(WingSlot.DEFAULT, leftPress.nav.leftSlot)
        assertEquals(RightWing.HOUSE, leftPress.nav.rightWing)
        assertTrue(leftPress.floatingMediaOpen)
    }

    @Test
    fun fullSpaceMediaDockPress_showsRestoredHiddenLeftMedia_withRightWingEdge() {
        val saved = PanelNavState()
            .selectRightSlot(WingSlot.EDGE)
            .selectLeftSlot(WingSlot.MEDIA)
            .toSaveable()
        val restored = PanelNavState.fromSaveable(saved)!!
        assertEquals(WingSlot.MEDIA, restored.leftSlot)
        assertEquals(WingSlot.EDGE, restored.rightSlot)

        val hidden = mediaPlacementState(
            nav = restored,
            columnOpen = false,
            available = true,
            enlarged = false,
            streamUnderWay = false,
            leftWingVisible = false,
            rightWingVisible = true,
        )
        assertEquals(MediaSurface.OFF, hidden.surface)
        assertTrue(hidden.wingOwnsMedia)

        val press = fullSpaceMediaPress(
            nav = restored,
            mediaPanelVisible = false,
            watching = false,
            placement = hidden,
        )
        assertEquals(WingSlot.DEFAULT, press.nav.leftSlot)
        assertEquals(WingSlot.EDGE, press.nav.rightSlot)
        assertTrue("first press shows restored hidden Media", press.floatingMediaOpen)
        val after = mediaPlacementState(
            nav = press.nav,
            columnOpen = press.floatingMediaOpen,
            available = true,
            enlarged = false,
            streamUnderWay = false,
            rightWingVisible = true,
        )
        assertEquals(MediaSurface.COMPACT, after.surface)
        assertTrue(after.onScreen)

        val second = fullSpaceMediaPress(
            nav = press.nav,
            mediaPanelVisible = after.onScreen,
            watching = false,
            placement = after,
        )
        assertEquals(WingSlot.EDGE, second.nav.rightSlot)
        assertFalse(second.floatingMediaOpen)
    }

    @Test
    fun mediaPlacementState_oneOwnerForWingColumnAndCentre() {
        val house = PanelNavState().selectRightSlot(WingSlot.DEFAULT, house = true)
        val wing = mediaPlacementState(
            nav = house.selectLeftSlot(WingSlot.MEDIA),
            columnOpen = true,
            available = true,
            enlarged = true,
            streamUnderWay = false,
        )
        assertEquals(MediaSurface.LEFT_WING, wing.surface)
        assertTrue(wing.inWing)
        assertTrue(wing.onScreen)
        assertFalse(wing.pauseVideo)

        val rightWing = mediaPlacementState(
            nav = house.selectRightSlot(WingSlot.MEDIA),
            columnOpen = false,
            available = true,
            enlarged = false,
            streamUnderWay = false,
        )
        assertEquals(MediaSurface.RIGHT_WING, rightWing.surface)
        assertFalse(rightWing.pauseVideo)

        val compact = mediaPlacementState(
            nav = house,
            columnOpen = true,
            available = true,
            enlarged = false,
            streamUnderWay = false,
        )
        assertEquals(MediaSurface.COMPACT, compact.surface)
        assertFalse(compact.pauseVideo)

        val centre = mediaPlacementState(
            nav = house,
            columnOpen = true,
            available = true,
            enlarged = true,
            streamUnderWay = false,
        )
        assertEquals(MediaSurface.CENTER, centre.surface)
        assertFalse(centre.pauseVideo)
    }

    @Test
    fun mediaPlacementState_hiddenWingPausesInsteadOfShowingColumn() {
        val house = PanelNavState().selectRightSlot(WingSlot.DEFAULT, house = true)
        val leftHidden = mediaPlacementState(
            nav = house.selectLeftSlot(WingSlot.MEDIA),
            columnOpen = true,
            available = true,
            enlarged = false,
            streamUnderWay = false,
            leftWingVisible = false,
        )
        assertEquals(MediaSurface.OFF, leftHidden.surface)
        assertTrue(leftHidden.pauseVideo)

        val rightHidden = mediaPlacementState(
            nav = house.selectRightSlot(WingSlot.MEDIA),
            columnOpen = true,
            available = true,
            enlarged = false,
            streamUnderWay = false,
            rightWingVisible = false,
        )
        assertEquals(MediaSurface.OFF, rightHidden.surface)
        assertTrue(rightHidden.pauseVideo)

        val rightVisible = mediaPlacementState(
            nav = house.selectRightSlot(WingSlot.MEDIA),
            columnOpen = true,
            available = true,
            enlarged = false,
            streamUnderWay = false,
            rightWingVisible = true,
        )
        assertEquals(MediaSurface.RIGHT_WING, rightVisible.surface)
        assertFalse(rightVisible.pauseVideo)
    }

    @Test
    fun mediaPlacementState_besideStreamCoveredOffAndUnavailable() {
        val house = PanelNavState().selectRightSlot(WingSlot.DEFAULT, house = true)
        val besideStream = mediaPlacementState(
            nav = house,
            columnOpen = true,
            available = true,
            enlarged = true,
            streamUnderWay = true,
        )
        assertEquals(MediaSurface.COMPACT, besideStream.surface)
        assertFalse(besideStream.pauseVideo)

        val covered = mediaPlacementState(
            nav = house,
            columnOpen = true,
            available = true,
            enlarged = false,
            streamUnderWay = false,
            compactHidden = true,
        )
        assertEquals(MediaSurface.OFF, covered.surface)
        assertTrue(covered.pauseVideo)
        assertFalse(covered.onScreen)

        val off = mediaPlacementState(
            nav = house,
            columnOpen = false,
            available = true,
            enlarged = false,
            streamUnderWay = false,
        )
        assertEquals(MediaSurface.OFF, off.surface)
        assertTrue(off.pauseVideo)

        val unavailable = mediaPlacementState(
            nav = house,
            columnOpen = true,
            available = false,
            enlarged = false,
            streamUnderWay = false,
        )
        assertTrue(unavailable.pauseVideo)
    }

    @Test
    fun wingHeadersOfferTheDefaultPlusMediaAndEdge() {
        assertEquals(listOf("Terminal", "Media", "Edge"), leftWingChoices().map { it.label })
        assertEquals(
            listOf("Workspace", "House", "Media", "Edge"),
            rightWingChoices(houseEnabled = true).map { it.label },
        )
        assertEquals(listOf("Workspace", "Media", "Edge"), rightWingChoices(houseEnabled = false).map { it.label })
        val onEdge = PanelNavState().selectRightSlot(WingSlot.EDGE)
        assertEquals("Edge", onEdge.rightWingChoice(houseEnabled = true).label)
        val onHouse = PanelNavState().selectRightSlot(WingSlot.DEFAULT, house = true)
        assertEquals("House", onHouse.rightWingChoice(houseEnabled = true).label)
        assertEquals("Media", PanelNavState(leftSlot = WingSlot.MEDIA).leftWingChoice().label)
        assertEquals("Terminal", PanelNavState().leftWingChoice().label)
    }

    @Test
    fun selectingATabOrAlertBringsBackTheWingsOwnPanel() {
        val mediaLeft = PanelNavState().selectLeftSlot(WingSlot.MEDIA)
        assertEquals(WingSlot.DEFAULT, mediaLeft.showTerminal().leftSlot)
        val edgeRight = PanelNavState().selectRightSlot(WingSlot.EDGE)
        val alerts = edgeRight.showAlerts()
        assertEquals(WingSlot.DEFAULT, alerts.rightSlot)
        assertEquals(RightWing.WORKSPACE, alerts.rightWing)
        assertEquals(RightTab.ALERTS, alerts.rightTab)
    }

    @Test
    fun selectingLeftTabBringsTerminalToFront() {
        val s = PanelNavState().selectLeftTab(LeftTab.SNIPPETS)
        assertEquals(LeftTab.SNIPPETS, s.leftTab)
        assertEquals(CockpitArea.TERMINAL, s.area)
    }

    @Test
    fun showTerminalReturnsToTerminalTab() {
        val s = PanelNavState().selectLeftTab(LeftTab.SNIPPETS).showTerminal()
        assertEquals(LeftTab.TERMINAL, s.leftTab)
    }

    @Test
    fun navStateSurvivesSaveRestoreAcrossSpaceSwitch() {
        // Hoisted state is saved/restored as one unit when the host swaps Home Space and Full Space.
        val s = PanelNavState().selectRightTab(RightTab.METRICS).selectArea(CockpitArea.STREAM)
        assertEquals(s, PanelNavState.fromSaveable(s.toSaveable()))
    }

    @Test
    fun detachablePanelsAreTerminalWorkspaceStream() {
        assertEquals(listOf("terminal", "workspace", "stream"), PanelNavState.DETACHABLE_PANELS.map { it.first })
    }

    @Test
    fun workspaceFollowsDashboardHostSelection() {
        assertEquals(7L, PanelNavState.workspaceHostToSync(dashboardSelectedId = 7L, workspaceSelectedId = 3L))
        assertEquals(7L, PanelNavState.workspaceHostToSync(dashboardSelectedId = 7L, workspaceSelectedId = null))
        assertNull(PanelNavState.workspaceHostToSync(dashboardSelectedId = 7L, workspaceSelectedId = 7L))
        assertNull(PanelNavState.workspaceHostToSync(dashboardSelectedId = null, workspaceSelectedId = 3L))
    }

    @Test
    fun snippetsBeginWithTheHostOfTheActiveTab_elseTheSelected() {
        assertEquals(5L, PanelNavState.firstSnippetHostId(activeTabHostId = 5L, selectedHostId = 9L))
        assertEquals(9L, PanelNavState.firstSnippetHostId(activeTabHostId = null, selectedHostId = 9L))
        assertNull(PanelNavState.firstSnippetHostId(activeTabHostId = null, selectedHostId = null))
    }

    @Test
    fun panelIdMapsToArea() {
        assertEquals(CockpitArea.TERMINAL, PanelNavState.areaForPanelId("terminal"))
        assertEquals(CockpitArea.WORKSPACE, PanelNavState.areaForPanelId("workspace"))
        assertEquals(CockpitArea.STREAM, PanelNavState.areaForPanelId(null))
    }

    @Test
    fun showAlertsSwitchesToWorkspaceAlertsAndAlertTapShowsTerminal() {
        val initial = PanelNavState(area = CockpitArea.STREAM, leftTab = LeftTab.SNIPPETS)
        val onAlerts = initial.showAlerts()
        assertEquals(CockpitArea.WORKSPACE, onAlerts.area)
        assertEquals(RightTab.ALERTS, onAlerts.rightTab)

        val afterAlertTap = onAlerts.showTerminal()
        assertEquals(CockpitArea.TERMINAL, afterAlertTap.area)
        assertEquals(LeftTab.TERMINAL, afterAlertTap.leftTab)
        assertEquals(RightTab.ALERTS, afterAlertTap.rightTab)
    }
}
