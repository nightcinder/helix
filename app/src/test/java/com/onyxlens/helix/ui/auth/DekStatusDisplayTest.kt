package com.onyxlens.helix.ui.auth

import com.onyxlens.helix.core.model.AuthError
import com.onyxlens.helix.core.model.AuthPhase
import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.core.model.DataStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class DekStatusDisplayTest {

    private val notChecked = DekDisplay(DekDisplayKind.NOT_CHECKED, "Sign in to check")
    private val checking = DekDisplay(DekDisplayKind.CHECKING, "Checking")
    private val unlocked = DekDisplay(DekDisplayKind.UNLOCKED, "Unlocked")
    private val locked = DekDisplay(DekDisplayKind.LOCKED, "Locked")
    private val expired = DekDisplay(DekDisplayKind.EXPIRED, "Expired")

    @Test
    fun defaultStateIsNotChecked() {
        assertEquals(notChecked, dekDisplay(AuthSessionState()))
    }

    @Test
    fun signedOutWithStaleUnlockedFlagIsNotChecked() {
        assertEquals(
            notChecked,
            dekDisplay(AuthSessionState(phase = AuthPhase.SIGNED_OUT, isDekUnlocked = true)),
        )
    }

    @Test
    fun authenticatingPasskeyIsNotChecked() {
        assertEquals(
            notChecked,
            dekDisplay(AuthSessionState(phase = AuthPhase.AUTHENTICATING_PASSKEY)),
        )
    }

    @Test
    fun authenticatingPasskeyWithStaleUnlockedFlagIsNotChecked() {
        assertEquals(
            notChecked,
            dekDisplay(
                AuthSessionState(
                    phase = AuthPhase.AUTHENTICATING_PASSKEY,
                    isDekUnlocked = true,
                ),
            ),
        )
    }

    @Test
    fun verifyingDekWithOldUnlockedFlagIsChecking() {
        assertEquals(
            checking,
            dekDisplay(AuthSessionState(phase = AuthPhase.VERIFYING_DEK, isDekUnlocked = true)),
        )
    }

    @Test
    fun errorWithUnrelatedFailureIsNotChecked() {
        assertEquals(
            notChecked,
            dekDisplay(
                AuthSessionState(
                    phase = AuthPhase.ERROR,
                    lastError = AuthError.Network("network unavailable"),
                ),
            ),
        )
    }

    @Test
    fun authenticatedWithUnlockedFlagIsUnlocked() {
        assertEquals(
            unlocked,
            dekDisplay(AuthSessionState(phase = AuthPhase.AUTHENTICATED, isDekUnlocked = true)),
        )
    }

    @Test
    fun authenticatedNotUnlockedWithLockedDataStatusIsLocked() {
        assertEquals(
            locked,
            dekDisplay(
                AuthSessionState(
                    phase = AuthPhase.AUTHENTICATED,
                    isDekUnlocked = false,
                    dataStatus = DataStatus(unlocked = false),
                ),
            ),
        )
    }

    @Test
    fun authenticatedNotUnlockedWithoutDataStatusIsNotChecked() {
        assertEquals(
            notChecked,
            dekDisplay(
                AuthSessionState(
                    phase = AuthPhase.AUTHENTICATED,
                    isDekUnlocked = false,
                    dataStatus = null,
                ),
            ),
        )
    }

    @Test
    fun dekExpiredWithoutDataStatusIsExpired() {
        assertEquals(
            expired,
            dekDisplay(AuthSessionState(phase = AuthPhase.DEK_EXPIRED, dataStatus = null)),
        )
    }

    @Test
    fun dekExpiredWithOldUnlockedFlagIsExpired() {
        assertEquals(
            expired,
            dekDisplay(AuthSessionState(phase = AuthPhase.DEK_EXPIRED, isDekUnlocked = true)),
        )
    }

    @Test
    fun dekExpiredWithStaleUnlockedDataStatusIsExpired() {
        assertEquals(
            expired,
            dekDisplay(
                AuthSessionState(
                    phase = AuthPhase.DEK_EXPIRED,
                    dataStatus = DataStatus(unlocked = true),
                ),
            ),
        )
    }

    @Test
    fun authenticatedWithDataExpiredDataStatusIsExpired() {
        assertEquals(
            expired,
            dekDisplay(
                AuthSessionState(
                    phase = AuthPhase.AUTHENTICATED,
                    dataStatus = DataStatus(code = AuthError.CODE_DATA_EXPIRED),
                ),
            ),
        )
    }

    @Test
    fun authenticatedWithDataExpiredErrorAndUnlockedFlagIsExpired() {
        assertEquals(
            expired,
            dekDisplay(
                AuthSessionState(
                    phase = AuthPhase.AUTHENTICATED,
                    isDekUnlocked = true,
                    lastError = AuthError.DataExpired(),
                ),
            ),
        )
    }

    @Test
    fun recoveryToUnlocked() {
        assertEquals(
            unlocked,
            dekDisplay(
                AuthSessionState(
                    phase = AuthPhase.AUTHENTICATED,
                    isDekUnlocked = true,
                    dataStatus = DataStatus(unlocked = true),
                    lastError = null,
                ),
            ),
        )
    }
}
