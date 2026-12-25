package com.onyxlens.helix.di

import android.os.Looper
import androidx.activity.ComponentActivity
import com.onyxlens.helix.house.FakeHouse
import com.onyxlens.helix.house.HouseLink
import com.onyxlens.helix.house.HouseRoom
import com.onyxlens.helix.house.HouseSource
import com.onyxlens.helix.house.lamp
import com.onyxlens.helix.ui.FakeAuthManager
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HouseWiringTest {

    private val auth = FakeAuthManager()
    private val house = FakeHouse(listOf(HouseRoom("studio", "Studio", listOf(lamp("ceiling", 80)))))
    private lateinit var activity: ComponentActivity

    @Before
    fun setUp() {
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    }

    /** Only what the House window takes from the container. Anything else fails. */
    private fun container(source: HouseSource?, enabled: Boolean): AppContainer = Proxy.newProxyInstance(
        AppContainer::class.java.classLoader,
        arrayOf(AppContainer::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "getHouseSource" -> source
            "getHouseEnabled" -> enabled
            "getAuthManager" -> auth
            else -> error("not for House: ${method.name}")
        }
    } as AppContainer

    @Test
    fun withoutASource_orWithHouseTurnedOff_thereIsNoModel() {
        assertNull(container(source = null, enabled = true).houseViewModel(activity))
        assertNull(container(source = house, enabled = false).houseViewModel(activity))
        assertNull(container(source = null, enabled = false).houseViewModel(activity))
    }

    @Test
    fun withASource_theActivityHasOneModel_thatFollowsTheSession() {
        val container = container(house, enabled = true)
        val model = container.houseViewModel(activity)
        assertNotNull(model)
        assertSame(model, container.houseViewModel(activity))

        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(HouseLink.CONNECTING, model?.uiState?.value?.link)
        auth._sessionState.value = auth._sessionState.value.copy(isAuthenticated = true)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(HouseLink.LIVE, model?.uiState?.value?.link)
    }
}
