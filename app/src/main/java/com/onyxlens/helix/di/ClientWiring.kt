package com.onyxlens.helix.di

import com.onyxlens.helix.core.model.AuthPhase
import com.onyxlens.helix.core.model.AuthSessionState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map

/**
 * Runs [opened] each time Termix can read its data again: after a sign-in from any screen, and when a check finds
 * that the key is open. Terminal tabs that closed for want of the key wait for that.
 */
internal suspend fun whenDataOpens(session: Flow<AuthSessionState>, opened: suspend () -> Unit) {
    session
        .map { it.phase == AuthPhase.AUTHENTICATED && it.isDekUnlocked }
        .distinctUntilChanged()
        .filter { it }
        .collect { opened() }
}
