package com.onyxlens.helix.ui.settings

import com.onyxlens.helix.core.model.AuthComponentState
import com.onyxlens.helix.core.model.AuthError
import com.onyxlens.helix.core.model.AuthPhase
import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.ui.state.AccountCheck
import com.onyxlens.helix.ui.state.after
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalKeyTest {

    private val open = AuthSessionState(phase = AuthPhase.AUTHENTICATED, isAuthenticated = true, isDekUnlocked = true)
    private val locked = AuthSessionState(phase = AuthPhase.DEK_EXPIRED, isAuthenticated = true)

    private fun offersSignIn(auth: AuthSessionState, check: AccountCheck? = null) =
        needsSignIn(auth, terminalKey(auth, check))

    @Test
    fun signInAgain_isOfferedWhenItWouldHelp() {
        assertFalse(offersSignIn(open))
        assertTrue(offersSignIn(locked))
        assertFalse("nobody looked yet", offersSignIn(open.copy(isDekUnlocked = false)))
        val noTermix = open.copy(termixStatus = open.termixStatus.copy(state = AuthComponentState.UNAUTHENTICATED))
        assertTrue(offersSignIn(noTermix))
    }

    @Test
    fun aCancelledSignIn_keepsTheButton() {
        val cancelled = locked.copy(phase = AuthPhase.ERROR, lastError = AuthError.PasskeyCancelled())
        assertTrue(offersSignIn(cancelled))
        assertEquals("The sign-in was cancelled.", accountProblem(cancelled, null))
    }

    @Test
    fun aCheck_isNewerThanTheSignIn() {
        val failed = open.copy(phase = AuthPhase.ERROR, lastError = AuthError.Network("timeout"))
        assertEquals(TerminalKey.UNLOCKED, terminalKey(failed, AccountCheck(keyUnlocked = true)))
        assertNull(accountProblem(failed, AccountCheck(keyUnlocked = true)))
        assertEquals(TerminalKey.LOCKED, terminalKey(open, AccountCheck(keyUnlocked = false)))
    }

    @Test
    fun anAnswer_doesNotOutliveTheSignInItAsked() {
        val answer = AccountCheck(keyUnlocked = true)
        assertEquals(answer, answer.after(AuthPhase.AUTHENTICATED, AuthPhase.AUTHENTICATED))
        assertNull(answer.after(AuthPhase.AUTHENTICATED, AuthPhase.DEK_EXPIRED))
        // The check itself failed: its answer is on the way, or already recorded as a problem.
        val running = AccountCheck(running = true)
        assertEquals(running, running.after(AuthPhase.AUTHENTICATED, AuthPhase.ERROR))
        val problem = AccountCheck(problem = "outpost unreachable")
        assertEquals(problem, problem.after(AuthPhase.AUTHENTICATED, AuthPhase.ERROR))
        assertNull(answer.after(AuthPhase.AUTHENTICATED, AuthPhase.ERROR))
        assertNull(running.after(AuthPhase.AUTHENTICATED, AuthPhase.AUTHENTICATING_PASSKEY))
    }
}
