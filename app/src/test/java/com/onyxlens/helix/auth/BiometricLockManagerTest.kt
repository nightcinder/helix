package com.onyxlens.helix.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BiometricLockManagerTest {

    @Test
    fun startsUnlocked() {
        val manager = BiometricLockManager(deviceSupportsAuth = { true })

        assertFalse(manager.state.value.isLocked)
        assertNull(manager.state.value.lastError)
    }

    @Test
    fun hasNoBackgroundLifecycleRelockHooks() {
        val methodNames = BiometricLockManager::class.java.declaredMethods.map { it.name }.toSet()

        assertFalse("onActivityStarted" in methodNames)
        assertFalse("onActivityStopped" in methodNames)
    }

    @Test
    fun neverLocksWhenDeviceHasNoAuthOrUserSignedOut() {
        val noAuthMgr = BiometricLockManager(deviceSupportsAuth = { false })
        noAuthMgr.lockNow(isAuthenticated = true)
        assertFalse(noAuthMgr.state.value.isLocked)

        val signedOutMgr = BiometricLockManager(deviceSupportsAuth = { true })
        signedOutMgr.lockNow(isAuthenticated = false)
        assertFalse(signedOutMgr.state.value.isLocked)
    }

    @Test
    fun lockNowLocksAndOnAuthenticatedUnlocksAndClearsError() {
        val manager = BiometricLockManager(deviceSupportsAuth = { true })

        manager.lockNow(isAuthenticated = true)
        assertTrue(manager.state.value.isLocked)

        manager.onAuthError("Cancelled")
        assertTrue(manager.state.value.isLocked)
        assertEquals("Cancelled", manager.state.value.lastError)

        manager.onAuthenticated()
        assertFalse(manager.state.value.isLocked)
        assertNull(manager.state.value.lastError)
    }

    @Test
    fun onSignOutUnlocksAndClearsError() {
        val manager = BiometricLockManager(deviceSupportsAuth = { true })

        manager.lockNow(isAuthenticated = true)
        manager.onAuthError("Cancelled")
        assertTrue(manager.state.value.isLocked)

        manager.onSignOut()
        assertFalse(manager.state.value.isLocked)
        assertNull(manager.state.value.lastError)
    }
}
