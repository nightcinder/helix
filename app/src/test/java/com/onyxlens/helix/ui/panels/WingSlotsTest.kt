package com.onyxlens.helix.ui.panels

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.onyxlens.helix.core.model.HostPluginSettings
import com.onyxlens.helix.core.model.SelkiesHostSettings
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.ui.FakeAuthManager
import com.onyxlens.helix.ui.FakeHomelabRepository
import com.onyxlens.helix.ui.FakeSpatialProbe
import com.onyxlens.helix.ui.cockpit.EmbeddedMediaHost
import com.onyxlens.helix.ui.cockpit.EmbeddedMediaState
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.DesktopViewModel
import com.onyxlens.helix.ui.state.FakeDesktopProxyFactory
import com.onyxlens.helix.ui.state.FakeSelkiesApi
import com.onyxlens.helix.ui.theme.HelixTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w800dp-h1200dp")
class WingSlotsTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun dashboardWith(hosts: List<TermixHost>, loading: Boolean = false): DashboardViewModel {
        val repo = FakeHomelabRepository().apply {
            _hosts.value = hosts
            _isLoading.value = loading
        }
        return DashboardViewModel(FakeAuthManager(), repo, DisplayBackendDetector(FakeSpatialProbe()))
    }

    private val edgeHost = TermixHost(
        id = 7,
        name = "edge-pc",
        ip = "192.0.2.70",
        pluginSettings = HostPluginSettings(SelkiesHostSettings(enableSelkies = true)),
    )

    @Test
    fun edgeHost_prefersTheHostNamedEdge() {
        val desktop = HostPluginSettings(SelkiesHostSettings(enableSelkies = true))
        val plain = TermixHost(id = 2, name = "box", ip = "192.0.2.2")
        val edgePc = TermixHost(id = 3, name = "edge-pc", ip = "192.0.2.3", pluginSettings = desktop)
        val otherDesktop = TermixHost(id = 4, name = "vdi", ip = "192.0.2.4", pluginSettings = desktop)
        assertEquals(edgePc, edgeDesktopHost(listOf(plain, otherDesktop, edgePc)))
        assertEquals(otherDesktop, edgeDesktopHost(listOf(plain, otherDesktop)))
        assertNull(edgeDesktopHost(listOf(plain)))
    }

    @Test
    fun edgeSlot_startsTheDesktopWithoutTakingTheCentre() {
        val api = FakeSelkiesApi()
        val factory = FakeDesktopProxyFactory()
        val auth = FakeAuthManager()
        val vm = DesktopViewModel(api, factory, auth, CoroutineScope(Dispatchers.Unconfined))
        val dashboard = dashboardWith(listOf(edgeHost))
        composeRule.setContent {
            HelixTheme { SlotEdgePanel(dashboard, vm, Modifier.fillMaxSize()) }
        }
        composeRule.waitUntil(5_000) { api.launches.isNotEmpty() }
        composeRule.waitForIdle()
        assertEquals(listOf(7L), api.launches)
        assertNull("the wing must not take the centre panel", vm.uiState.value.activeHostId)
    }

    @Test
    fun edgeSlot_closeShowsLaunchEdge_andLaunchStartsItAgain() {
        val api = FakeSelkiesApi()
        val vm = DesktopViewModel(
            api,
            FakeDesktopProxyFactory(),
            FakeAuthManager(),
            CoroutineScope(Dispatchers.Unconfined),
        )
        val dashboard = dashboardWith(listOf(edgeHost))
        composeRule.setContent {
            HelixTheme { SlotEdgePanel(dashboard, vm, Modifier.fillMaxSize()) }
        }
        composeRule.waitUntil(5_000) { api.launches.isNotEmpty() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Close").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Launch Edge").assertIsDisplayed()
        composeRule.onNodeWithText("Launch Edge").performClick()
        composeRule.waitUntil(5_000) { api.launches.size == 2 }
        assertEquals(listOf(7L, 7L), api.launches)
    }

    @Test
    fun edgeSlot_aDesktopAlreadyInTheCentreMovesIntoTheWing_andGivesTheCentreBack() {
        val api = FakeSelkiesApi()
        val vm = DesktopViewModel(
            api,
            FakeDesktopProxyFactory(),
            FakeAuthManager(),
            CoroutineScope(Dispatchers.Unconfined),
        )
        val dashboard = dashboardWith(listOf(edgeHost))
        composeRule.runOnUiThread { vm.open(edgeHost) }
        composeRule.waitUntil(5_000) { api.launches.isNotEmpty() }
        assertEquals(7L, vm.uiState.value.activeHostId)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            HelixTheme { SlotEdgePanel(dashboard, vm, Modifier.fillMaxSize()) }
        }
        composeRule.onNodeWithText("Desktop is open in the main area").assertIsDisplayed()
        composeRule.onNodeWithText("Launch Edge").assertDoesNotExist()
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        assertNull(vm.uiState.value.activeHostId)
        assertEquals(1, api.launches.size)
        composeRule.onNodeWithText("Desktop · edge-pc").assertIsDisplayed()
    }

    @Test
    fun edgeSlot_whileTermixLoads_saysItIsCheckingInsteadOfUnavailable() {
        val dashboard = dashboardWith(emptyList(), loading = true)
        val vm = DesktopViewModel(
            FakeSelkiesApi(),
            FakeDesktopProxyFactory(),
            FakeAuthManager(),
            CoroutineScope(Dispatchers.Unconfined),
        )
        composeRule.setContent {
            HelixTheme { SlotEdgePanel(dashboard, vm, Modifier.fillMaxSize()) }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Checking for Edge").assertIsDisplayed()
    }

    @Test
    fun edgeSlot_withoutADesktopHost_explainsInsteadOfShowingAnEmptyPanel() {
        val dashboard = dashboardWith(listOf(TermixHost(id = 1, name = "core", ip = "192.0.2.10")))
        composeRule.setContent {
            HelixTheme { SlotEdgePanel(dashboard, null, Modifier.fillMaxSize()) }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Edge is not available").assertIsDisplayed()
        composeRule.onNodeWithText("This window has no desktop viewer.").assertIsDisplayed()
    }

    @Test
    fun mediaSlot_unavailableShowsAReason() {
        val unavailable = object : EmbeddedMediaHost {
            override val id = "none"
            override val providesOwnVideoSurface = false

            @Composable
            override fun isAvailable() = false

            @Composable
            override fun hasVideo() = false

            @Composable
            override fun Content(state: EmbeddedMediaState, modifier: Modifier) {
                Box(modifier) { Text("should not render") }
            }
        }
        composeRule.setContent {
            HelixTheme { SlotMediaPanel(unavailable, onOpenSettings = {}, modifier = Modifier.fillMaxSize()) }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Media is not available").assertIsDisplayed()
        composeRule.onNodeWithText("No media source is available on this device.").assertIsDisplayed()
    }

    @Test
    fun wingChoices_offerMediaAndEdgeOnBothWings() {
        assertEquals(
            listOf("Media", "Edge"),
            leftWingChoices().filter { it.slot != WingSlot.DEFAULT }.map { it.label },
        )
        assertEquals(
            listOf("Media", "Edge"),
            rightWingChoices(true).filter { it.slot != WingSlot.DEFAULT }.map { it.label },
        )
        assertTrue(rightWingChoices(false).none { it.house })
    }
}
