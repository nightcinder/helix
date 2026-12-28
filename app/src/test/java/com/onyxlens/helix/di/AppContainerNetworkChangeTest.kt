package com.onyxlens.helix.di

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import com.onyxlens.helix.auth.AuthentikPasskeyAuthManager
import com.onyxlens.helix.auth.EncryptedCookieJar
import com.onyxlens.helix.auth.InMemoryCryptoStore
import com.onyxlens.helix.auth.TermixSessionStore
import com.onyxlens.helix.core.auth.PasskeyAssertionRequester
import okhttp3.OkHttpClient
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppContainerNetworkChangeTest {

    private fun network(netId: Int): Network =
        Network::class.java
            .getDeclaredConstructor(Int::class.javaPrimitiveType)
            .apply { isAccessible = true }
            .newInstance(netId)

    private fun wifiCapabilities(): NetworkCapabilities {
        val caps = NetworkCapabilities()
        NetworkCapabilities::class.java
            .getDeclaredMethod("addTransportType", Int::class.javaPrimitiveType)
            .apply { isAccessible = true }
            .invoke(caps, NetworkCapabilities.TRANSPORT_WIFI)
        return caps
    }

    private fun clearCount(manager: AuthentikPasskeyAuthManager): Int {
        val recoveryField = AuthentikPasskeyAuthManager::class.java.getDeclaredField("recovery")
        recoveryField.isAccessible = true
        val recovery = recoveryField.get(manager)
        val forgetsField = recovery.javaClass.getDeclaredField("forgets")
        forgetsField.isAccessible = true
        return forgetsField.getInt(recovery)
    }

    private fun setDelegate(container: DefaultAppContainer, name: String, value: Lazy<*>) {
        val field = DefaultAppContainer::class.java.getDeclaredField("$name\$delegate")
        field.isAccessible = true
        field.set(container, value)
    }

    @Test
    fun aNetworkChange_clearsRecoveryBackoff() {
        val app = RuntimeEnvironment.getApplication()
        val cm = requireNotNull(app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager)
        val shadowCm = shadowOf(cm)
        shadowCm.setDefaultNetworkActive(false)

        val container = DefaultAppContainer(app)
        val memory = InMemoryCryptoStore()
        val jar = EncryptedCookieJar(memory)
        val session = TermixSessionStore(memory)
        val manager = AuthentikPasskeyAuthManager(
            httpClient = OkHttpClient(),
            cookieJar = jar,
            session = session,
            passkeyRequester = PasskeyAssertionRequester { Result.failure(IllegalStateException("unused")) },
        )
        setDelegate(container, "sessionStore", lazyOf(session))
        val authField = DefaultAppContainer::class.java.getDeclaredField("authentikPasskeyAuthManagerLazy")
        authField.isAccessible = true
        authField.set(container, lazyOf(manager))

        // Starting the monitor registers the default-network callback with ConnectivityManager.
        container.networkLocation
        val deadline = System.nanoTime() + 5_000_000_000L
        while (shadowCm.networkCallbacks.isEmpty() && System.nanoTime() < deadline) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        val callback = shadowCm.networkCallbacks.single()

        val wifi = network(101)
        shadowCm.setNetworkCapabilities(wifi, wifiCapabilities())
        shadowCm.setLinkProperties(wifi, LinkProperties())
        callback.onAvailable(wifi)

        while (clearCount(manager) == 0 && System.nanoTime() < deadline) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertTrue("a network change clears the recovery backoff", clearCount(manager) > 0)
    }
}
