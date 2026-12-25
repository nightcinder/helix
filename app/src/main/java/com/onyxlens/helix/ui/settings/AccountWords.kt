package com.onyxlens.helix.ui.settings

import com.onyxlens.helix.core.model.AuthComponentState
import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.ui.auth.DekDisplayKind
import com.onyxlens.helix.ui.auth.dekDisplay

/** The key that opens terminals and consoles. A terminal that finds it locked offers the way back itself. */
internal fun terminalKeyWord(auth: AuthSessionState): String = when (dekDisplay(auth).kind) {
    DekDisplayKind.UNLOCKED -> "Unlocked"
    DekDisplayKind.LOCKED, DekDisplayKind.EXPIRED -> "Locked"
    DekDisplayKind.NOT_CHECKED, DekDisplayKind.CHECKING -> "Not checked yet"
}

internal fun connectionWord(state: AuthComponentState): String = when (state) {
    AuthComponentState.VALID -> "Connected"
    AuthComponentState.REFRESHING -> "Connecting"
    AuthComponentState.EXPIRED -> "Expired"
    AuthComponentState.UNAUTHENTICATED -> "Not connected"
    AuthComponentState.ERROR -> "Error"
    AuthComponentState.UNKNOWN -> "Not checked yet"
}

internal fun accountSummary(auth: AuthSessionState): String = auth.username ?: "Signed in"
