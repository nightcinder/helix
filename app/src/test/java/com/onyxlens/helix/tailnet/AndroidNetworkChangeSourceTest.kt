package com.onyxlens.helix.tailnet

import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidNetworkChangeSourceTest {

    private fun network(netId: Int): Network =
        Network::class.java
            .getDeclaredConstructor(Int::class.javaPrimitiveType)
            .apply { isAccessible = true }
            .newInstance(netId)

    // addTransportType is @hide in the public SDK; Robolectric's android-all exposes it. Builder is API 31,
    // and minSdk is 30, so the test avoids it.
    private fun wifiCapabilities(): NetworkCapabilities {
        val caps = NetworkCapabilities()
        NetworkCapabilities::class.java
            .getDeclaredMethod("addTransportType", Int::class.javaPrimitiveType)
            .apply { isAccessible = true }
            .invoke(caps, NetworkCapabilities.TRANSPORT_WIFI)
        return caps
    }

    @Test
    fun firstNetworkAfterOfflineStart_isEmitted_notSwallowedBySeed() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val cm = requireNotNull(context.getSystemService(ConnectivityManager::class.java))
        val shadow = shadowOf(cm)
        // Offline start: no default network when the callback registers.
        shadow.setDefaultNetworkActive(false)
        assertEquals(null, cm.activeNetwork)

        val events = mutableListOf<NetworkChangeEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            AndroidNetworkChangeSource.changes(context).collect { events += it }
        }
        testScheduler.runCurrent()
        val callback = shadow.networkCallbacks.single()

        // Wi-Fi comes up after the offline start: this is the change that must reach the monitor.
        val wifi = network(101)
        shadow.setNetworkCapabilities(wifi, wifiCapabilities())
        shadow.setLinkProperties(wifi, LinkProperties())
        callback.onAvailable(wifi)
        testScheduler.runCurrent()

        assertEquals(listOf(NetworkChangeKind.AVAILABLE), events.map { it.kind })
    }
}
