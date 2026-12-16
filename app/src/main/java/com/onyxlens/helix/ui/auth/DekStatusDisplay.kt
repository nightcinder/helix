package com.onyxlens.helix.ui.auth

import com.onyxlens.helix.core.model.AuthError
import com.onyxlens.helix.core.model.AuthPhase
import com.onyxlens.helix.core.model.AuthSessionState

enum class DekDisplayKind { NOT_CHECKED, CHECKING, UNLOCKED, LOCKED, EXPIRED }

data class DekDisplay(val kind: DekDisplayKind, val label: String)

private val NOT_CHECKED = DekDisplay(DekDisplayKind.NOT_CHECKED, "Sign in to check")

/** Pure rule, no Android or Compose types. First matching rule wins. */
fun dekDisplay(state: AuthSessionState): DekDisplay = when {
    state.phase == AuthPhase.SIGNED_OUT -> NOT_CHECKED
    state.phase == AuthPhase.VERIFYING_DEK -> DekDisplay(DekDisplayKind.CHECKING, "Checking")
    state.phase == AuthPhase.DEK_EXPIRED ||
        state.lastError is AuthError.DataExpired ||
        state.dataStatus?.isDataExpired == true -> DekDisplay(DekDisplayKind.EXPIRED, "Expired")
    state.phase != AuthPhase.AUTHENTICATED -> NOT_CHECKED
    state.isDekUnlocked -> DekDisplay(DekDisplayKind.UNLOCKED, "Unlocked")
    state.dataStatus != null -> DekDisplay(DekDisplayKind.LOCKED, "Locked")
    else -> NOT_CHECKED
}
