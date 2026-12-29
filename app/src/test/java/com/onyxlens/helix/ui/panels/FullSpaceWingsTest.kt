package com.onyxlens.helix.ui.panels

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.onyxlens.helix.core.model.HostPluginSettings
import com.onyxlens.helix.core.model.SelkiesHostSettings
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.ui.FakeAuthManager
import com.onyxlens.helix.ui.FakeClipboardBridge
import com.onyxlens.helix.ui.FakeHomelabRepository
import com.onyxlens.helix.ui.FakeMoonlightStreamClient
import com.onyxlens.helix.ui.FakeSpatialProbe
import com.onyxlens.helix.ui.cockpit.EmbeddedMediaHost
import com.onyxlens.helix.ui.cockpit.EmbeddedMediaState
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.DesktopSession
import com.onyxlens.helix.ui.state.DesktopViewModel
import com.onyxlens.helix.ui.state.FakeDesktopProxyFactory
import com.onyxlens.helix.ui.state.FakeSelkiesApi
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1600dp-h800dp")
class FullSpaceWingsTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val edgeHost = TermixHost(
        id = 7,
        name = "edge-pc",
        ip = "192.0.2.70",
        pluginSettings = HostPluginSettings(SelkiesHostSettings(enableSelkies = true)),
    )

    private val mediaHost = object : EmbeddedMediaHost {
        override val id: String = "test-media"
        override val providesOwnVideoSurface: Boolean = false

        @Composable
        override fun isAvailable(): Boolean = true

        @Composable
        override fun hasVideo(): Boolean = false

        @Composable
        override fun Content(state: EmbeddedMediaState, modifier: Modifier) {
            Text("media content", modifier)
        }
    }

    private fun dashboardWith(hosts: List<TermixHost>, loading: Boolean = false): DashboardViewModel {
        val repo = FakeHomelabRepository().apply {
            _hosts.value = hosts
            _isLoading.value = loading
        }
        return DashboardViewModel(FakeAuthManager(), repo, DisplayBackendDetector(FakeSpatialProbe()))
    }

    private fun desktopViewModel(api: FakeSelkiesApi): DesktopViewModel =
        DesktopViewModel(api, FakeDesktopProxyFactory(), FakeAuthManager(), CoroutineScope(Dispatchers.Unconfined))

    @Test
    fun rightWingHeader_switchesSlots_andKeepsHouseAcrossMediaAndEdge() {
        val dashboard = dashboardWith(emptyList())
        var nav by mutableStateOf(PanelNavState().selectRightSlot(WingSlot.DEFAULT, house = true))
        composeRule.setContent {
            HelixTheme {
                FullSpaceWingPanel(
                    side = WingSide.RIGHT,
                    nav = nav,
                    onNavChange = { nav = it },
                    houseEnabled = true,
                    mediaHost = mediaHost,
                    onOpenSettings = {},
                    dashboardViewModel = dashboard,
                    desktopViewModel = null,
                    modifier = Modifier.fillMaxSize(),
                ) { modifier ->
                    Text(if (nav.rightWing == RightWing.HOUSE) "house default" else "workspace default", modifier)
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("house default").assertIsDisplayed()

        composeRule.onNodeWithText("Media").performClick()
        composeRule.waitForIdle()
        assertEquals(WingSlot.MEDIA, nav.rightSlot)
        assertEquals(RightWing.HOUSE, nav.rightWing)
        composeRule.onNodeWithText("media content").assertIsDisplayed()

        composeRule.onNodeWithText("House").performClick()
        composeRule.waitForIdle()
        assertEquals(WingSlot.DEFAULT, nav.rightSlot)
        assertEquals(RightWing.HOUSE, nav.rightWing)
        composeRule.onNodeWithText("house default").assertIsDisplayed()

        composeRule.onNodeWithText("Edge").performClick()
        composeRule.waitForIdle()
        assertEquals(WingSlot.EDGE, nav.rightSlot)
        assertEquals(RightWing.HOUSE, nav.rightWing)
        composeRule.onNodeWithText("Edge is not available").assertIsDisplayed()

        composeRule.onNodeWithText("Workspace").performClick()
        composeRule.waitForIdle()
        assertEquals(WingSlot.DEFAULT, nav.rightSlot)
        assertEquals(RightWing.WORKSPACE, nav.rightWing)
        composeRule.onNodeWithText("workspace default").assertIsDisplayed()
    }

    @Test
    fun floatingMediaOpen_thenWingMediaHeaderSelected_andWingClosed_doesNotReopenFloatingMedia() {
        val dashboard = dashboardWith(emptyList())
        var nav by mutableStateOf(PanelNavState().selectRightSlot(WingSlot.DEFAULT, house = true))
        var floatingOpen by mutableStateOf(true)
        composeRule.setContent {
            HelixTheme {
                Column(Modifier.fillMaxSize()) {
                    val placement = mediaPlacementState(
                        nav = nav,
                        columnOpen = floatingOpen,
                        available = true,
                        enlarged = false,
                        streamUnderWay = false,
                    )
                    Text("placement ${placement.surface}")
                    FullSpaceWingPanel(
                        side = WingSide.RIGHT,
                        nav = nav,
                        onNavChange = { nav = it },
                        houseEnabled = true,
                        mediaHost = mediaHost,
                        onOpenSettings = {},
                        dashboardViewModel = dashboard,
                        desktopViewModel = null,
                        modifier = Modifier.weight(1f).fillMaxSize(),
                        onCloseFloatingMedia = { floatingOpen = false },
                    ) { modifier ->
                        Text(if (nav.rightWing == RightWing.HOUSE) "house default" else "workspace default", modifier)
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("placement COMPACT").assertIsDisplayed()

        composeRule.onNodeWithText("Media").performClick()
        composeRule.waitForIdle()
        assertEquals(WingSlot.MEDIA, nav.rightSlot)
        assertEquals(RightWing.HOUSE, nav.rightWing)
        assertFalse("taking Media in a wing closes the floating panel", floatingOpen)
        composeRule.onNodeWithText("placement RIGHT_WING").assertIsDisplayed()

        composeRule.onNodeWithText("House").performClick()
        composeRule.waitForIdle()
        assertEquals(WingSlot.DEFAULT, nav.rightSlot)
        assertEquals(RightWing.HOUSE, nav.rightWing)
        assertFalse("closing the wing must not resurrect the floating panel", floatingOpen)
        composeRule.onNodeWithText("placement OFF").assertIsDisplayed()
        composeRule.onNodeWithText("house default").assertIsDisplayed()
    }

    @Test
    fun floatingMediaOpen_thenWingMediaDockPress_closesWingAndFloatingPanel_withHouseKept() {
        val dashboard = dashboardWith(emptyList())
        var nav by mutableStateOf(
            PanelNavState().selectRightSlot(WingSlot.DEFAULT, house = true).selectRightSlot(WingSlot.MEDIA),
        )
        var floatingOpen by mutableStateOf(true)
        composeRule.setContent {
            HelixTheme {
                Column(Modifier.fillMaxSize()) {
                    val placement = mediaPlacementState(
                        nav = nav,
                        columnOpen = floatingOpen,
                        available = true,
                        enlarged = false,
                        streamUnderWay = false,
                    )
                    Text("placement ${placement.surface}")
                    Text(
                        "dock media",
                        Modifier.clickable {
                            val press = fullSpaceMediaPress(
                                nav = nav,
                                mediaPanelVisible = floatingOpen,
                                watching = false,
                            )
                            nav = press.nav
                            floatingOpen = press.floatingMediaOpen
                        },
                    )
                    FullSpaceWingPanel(
                        side = WingSide.RIGHT,
                        nav = nav,
                        onNavChange = { nav = it },
                        houseEnabled = true,
                        mediaHost = mediaHost,
                        onOpenSettings = {},
                        dashboardViewModel = dashboard,
                        desktopViewModel = null,
                        modifier = Modifier.weight(1f).fillMaxSize(),
                        onCloseFloatingMedia = { floatingOpen = false },
                    ) { modifier ->
                        Text(if (nav.rightWing == RightWing.HOUSE) "house default" else "workspace default", modifier)
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("placement RIGHT_WING").assertIsDisplayed()

        composeRule.onNodeWithText("dock media").performClick()
        composeRule.waitForIdle()
        assertEquals(WingSlot.DEFAULT, nav.rightSlot)
        assertEquals(RightWing.HOUSE, nav.rightWing)
        assertFalse("the dock press closes the stale floating panel too", floatingOpen)
        composeRule.onNodeWithText("placement OFF").assertIsDisplayed()
        composeRule.onNodeWithText("house default").assertIsDisplayed()
    }

    @Test
    fun leftWingHeader_selectsMediaAndEdge_andReturnsToTerminal() {
        val dashboard = dashboardWith(emptyList())
        var nav by mutableStateOf(PanelNavState())
        composeRule.setContent {
            HelixTheme {
                FullSpaceWingPanel(
                    side = WingSide.LEFT,
                    nav = nav,
                    onNavChange = { nav = it },
                    houseEnabled = false,
                    mediaHost = mediaHost,
                    onOpenSettings = {},
                    dashboardViewModel = dashboard,
                    desktopViewModel = null,
                    modifier = Modifier.fillMaxSize(),
                ) { modifier ->
                    Text("terminal default", modifier)
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("terminal default").assertIsDisplayed()

        composeRule.onNodeWithText("Media").performClick()
        composeRule.waitForIdle()
        assertEquals(WingSlot.MEDIA, nav.leftSlot)
        composeRule.onNodeWithText("media content").assertIsDisplayed()

        composeRule.onNodeWithText("Edge").performClick()
        composeRule.waitForIdle()
        assertEquals(WingSlot.EDGE, nav.leftSlot)
        composeRule.onNodeWithText("Edge is not available").assertIsDisplayed()

        composeRule.onNodeWithText("Terminal").performClick()
        composeRule.waitForIdle()
        assertEquals(WingSlot.DEFAULT, nav.leftSlot)
        composeRule.onNodeWithText("terminal default").assertIsDisplayed()
    }

    private class WingAndCentre(
        val api: FakeSelkiesApi,
        val desktop: DesktopViewModel,
        val nav: MutableState<PanelNavState>,
    )

    private fun showWingAndCentre(): WingAndCentre {
        val api = FakeSelkiesApi()
        val desktop = desktopViewModel(api)
        val dashboard = dashboardWith(listOf(edgeHost))
        val stream = StreamViewModel(FakeMoonlightStreamClient(), FakeClipboardBridge())
        val nav = mutableStateOf(
            PanelNavState().selectLeftSlot(WingSlot.EDGE).selectRightSlot(WingSlot.DEFAULT, house = true),
        )
        composeRule.setContent {
            HelixTheme {
                Column(Modifier.fillMaxSize()) {
                    CenterPanel(
                        streamViewModel = stream,
                        dashboardViewModel = dashboard,
                        monitoringViewModel = null,
                        desktopViewModel = desktop,
                        modifier = Modifier.weight(1f).fillMaxSize(),
                    )
                    FullSpaceWingPanel(
                        side = WingSide.LEFT,
                        nav = nav.value,
                        onNavChange = { nav.value = it },
                        houseEnabled = true,
                        mediaHost = mediaHost,
                        onOpenSettings = {},
                        dashboardViewModel = dashboard,
                        desktopViewModel = desktop,
                        modifier = Modifier.weight(1f).fillMaxSize(),
                    ) { modifier ->
                        Text("terminal default", modifier)
                    }
                }
            }
        }
        composeRule.waitUntil(5_000) {
            api.launches.isNotEmpty() && desktop.uiState.value.session(edgeHost.id) is DesktopSession.Ready
        }
        composeRule.waitForIdle()
        return WingAndCentre(api, desktop, nav)
    }

    private fun openInCentre(scene: WingAndCentre) {
        composeRule.runOnUiThread {
            scene.nav.value = openDesktopInCentre(scene.nav.value, edgeHost, scene.desktop)
        }
        composeRule.waitForIdle()
    }

    @Test
    fun openingSameHostInCentreFromWingEdge_returnsWingToDefault_andShowsOneViewer() {
        val scene = showWingAndCentre()
        assertEquals(listOf(7L), scene.api.launches)
        assertNull("a wing Edge panel must not take the centre", scene.desktop.uiState.value.activeHostId)
        composeRule.onAllNodesWithText("Desktop · edge-pc").assertCountEquals(1)

        openInCentre(scene)
        assertEquals(WingSlot.DEFAULT, scene.nav.value.leftSlot)
        assertEquals(RightWing.HOUSE, scene.nav.value.rightWing)
        assertEquals(edgeHost.id, scene.desktop.uiState.value.activeHostId)
        assertEquals(listOf(7L), scene.api.launches)
        composeRule.onNodeWithText("terminal default").assertIsDisplayed()
        composeRule.onAllNodesWithText("Desktop · edge-pc").assertCountEquals(1)
    }

    @Test
    fun afterClosingCentre_reopeningWingEdge_launchesFreshSession() {
        val scene = showWingAndCentre()
        openInCentre(scene)
        composeRule.onNodeWithText("Close").performClick()
        composeRule.waitForIdle()
        assertNull(scene.desktop.uiState.value.activeHostId)
        assertTrue(scene.desktop.uiState.value.sessions.isEmpty())

        composeRule.onNodeWithText("Edge").performClick()
        composeRule.waitUntil(5_000) {
            scene.api.launches.size == 2 && scene.desktop.uiState.value.session(edgeHost.id) is DesktopSession.Ready
        }
        composeRule.waitForIdle()
        assertEquals(listOf(7L, 7L), scene.api.launches)
        assertEquals(WingSlot.EDGE, scene.nav.value.leftSlot)
        assertNull("the wing keeps the desktop out of the centre", scene.desktop.uiState.value.activeHostId)
        val session = scene.desktop.uiState.value.session(edgeHost.id) as DesktopSession.Ready
        assertEquals("token-2", session.token)
        assertTrue(scene.api.closes.contains("token-1"))
        composeRule.onAllNodesWithText("Desktop · edge-pc").assertCountEquals(1)
    }
}
