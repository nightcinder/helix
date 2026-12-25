package com.onyxlens.helix.di

import com.onyxlens.helix.core.model.AuthPhase
import com.onyxlens.helix.core.model.AuthSessionState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ClientWiringTest {
    private val open = AuthSessionState(phase = AuthPhase.AUTHENTICATED, isAuthenticated = true, isDekUnlocked = true)
    private val locked = open.copy(phase = AuthPhase.DEK_EXPIRED, isDekUnlocked = false)

    private fun opensAfter(vararg states: AuthSessionState): Int {
        var opened = 0
        runTest {
            val session = MutableStateFlow(states.first())
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { whenDataOpens(session) { opened++ } }
            states.drop(1).forEach { session.value = it }
        }
        return opened
    }

    @Test
    fun aSignInElsewhere_isToldOnce() {
        val passkey = locked.copy(phase = AuthPhase.AUTHENTICATING_PASSKEY)
        val named = open.copy(username = "someone")
        assertEquals(1, opensAfter(locked, passkey, open, named, named.copy(lastUpdatedEpochMs = 5)))
    }

    @Test
    fun aSecondSignIn_isToldAgain() {
        assertEquals(2, opensAfter(locked, open, locked, open))
    }

    @Test
    fun aCheckThatFindsTheKeyOpen_isToldToo() {
        assertEquals(2, opensAfter(open, open.copy(phase = AuthPhase.VERIFYING_DEK), open))
    }

    @Test
    fun aSignInWithoutTheKey_orThatFails_isNotTold() {
        val failed = locked.copy(phase = AuthPhase.ERROR)
        assertEquals(0, opensAfter(locked, failed, open.copy(isDekUnlocked = false), AuthSessionState()))
    }

}
