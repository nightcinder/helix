package com.onyxlens.helix.ui.panels

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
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

    private fun dashboardWith(hosts: List<TermixHost>): DashboardViewModel {
        val repo = FakeHomelabRepository().apply { _hosts.value = hosts }
        return DashboardViewModel(FakeAuthManager(), repo, DisplayBackendDetector(FakeSpatialProbe()))
    }

    @Test
    fun edgeHost_prefersTheHostNamedEdge() {
        val desktop = HostPluginSettings(SelkiesHostSettings(enableSelkies = true))
        val plain = TermixHost(id = 2, name = "box", ip = "192.0.2.2")
        val msedge = TermixHost(id = 3, name = "msedge", ip = "192.0.2.3", pluginSettings = desktop)
        val otherDesktop = TermixHost(id = 4, name = "vdi", ip = "192.0.2.4", pluginSettings = desktop)
        assertEquals(msedge, edgeDesktopHost(listOf(plain, otherDesktop, msedge)))
        assertEquals(otherDesktop, edgeDesktopHost(listOf(plain, otherDesktop)))
        assertNull(edgeDesktopHost(listOf(plain)))
    }

    @Test
    fun edgeSlot_startsTheDesktopWithoutTakingTheCentre() {
        val host = TermixHost(
            id = 7,
            name = "msedge",
            ip = "192.0.2.70",
            pluginSettings = HostPluginSettings(SelkiesHostSettings(enableSelkies = true)),
        )
        val api = FakeSelkiesApi()
        val factory = FakeDesktopProxyFactory()
        val auth = FakeAuthManager()
        val vm = DesktopViewModel(api, factory, auth, CoroutineScope(Dispatchers.Unconfined))
        val dashboard = dashboardWith(listOf(host))
        composeRule.setContent {
            HelixTheme { SlotEdgePanel(dashboard, vm, Modifier.fillMaxSize()) }
        }
        composeRule.waitUntil(5_000) { api.launches.isNotEmpty() }
        composeRule.waitForIdle()
        assertEquals(listOf(7L), api.launches)
        assertNull("the wing must not take the centre panel", vm.uiState.value.activeHostId)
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
