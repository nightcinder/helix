package com.onyxlens.helix.ui.settings

import com.onyxlens.helix.core.model.AuthComponentState
import com.onyxlens.helix.core.model.AuthError
import com.onyxlens.helix.core.model.AuthPhase
import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.ui.auth.DekDisplayKind
import com.onyxlens.helix.ui.auth.dekDisplay
import com.onyxlens.helix.ui.state.AccountCheck

/** The key that opens terminals and consoles. Termix has it only while the sign-in is fresh enough. */
internal enum class TerminalKey(val word: String) {
    UNLOCKED("Unlocked"),
    LOCKED("Locked"),
    NOT_KNOWN("Not checked yet"),
}

internal fun terminalKey(auth: AuthSessionState, check: AccountCheck?): TerminalKey {
    val checked = check?.keyUnlocked
    if (checked != null) return if (checked) TerminalKey.UNLOCKED else TerminalKey.LOCKED
    return when (dekDisplay(auth).kind) {
        DekDisplayKind.UNLOCKED -> TerminalKey.UNLOCKED
        DekDisplayKind.LOCKED, DekDisplayKind.EXPIRED -> TerminalKey.LOCKED
        DekDisplayKind.NOT_CHECKED, DekDisplayKind.CHECKING -> TerminalKey.NOT_KNOWN
    }
}

internal val AuthSessionState.isSigningIn: Boolean
    get() = phase == AuthPhase.AUTHENTICATING_PASSKEY || phase == AuthPhase.ESTABLISHING_OUTPOST_COOKIES ||
        phase == AuthPhase.COMPLETING_TERMIX_OIDC || phase == AuthPhase.VERIFYING_DEK

private val NOT_CONNECTED =
    setOf(AuthComponentState.UNAUTHENTICATED, AuthComponentState.EXPIRED, AuthComponentState.ERROR)

/** Signing in again would mend something: the key, a service that does not know Helix, or a sign-in that failed. */
internal fun needsSignIn(auth: AuthSessionState, key: TerminalKey): Boolean =
    key == TerminalKey.LOCKED ||
        (auth.phase == AuthPhase.ERROR && key != TerminalKey.UNLOCKED) ||
        auth.authentikStatus.state in NOT_CONNECTED ||
        auth.termixStatus.state in NOT_CONNECTED

internal fun connectionWord(state: AuthComponentState): String = when (state) {
    AuthComponentState.VALID -> "Connected"
    AuthComponentState.REFRESHING -> "Connecting"
    AuthComponentState.EXPIRED -> "Expired"
    AuthComponentState.UNAUTHENTICATED -> "Not connected"
    AuthComponentState.ERROR -> "Error"
    AuthComponentState.UNKNOWN -> "Not checked yet"
}

internal fun accountSummary(auth: AuthSessionState): String =
    if (auth.isAuthenticated) auth.username ?: "Signed in" else "Not signed in"

/** What went wrong last. The answer of a check is newer than what the sign-in left behind. */
internal fun accountProblem(auth: AuthSessionState, check: AccountCheck?): String? {
    if (check != null) return check.problem?.let { "The check did not work. $it" }
    return when (val error = auth.lastError) {
        // The line about the key says that already.
        null, is AuthError.DataExpired -> null
        is AuthError.PasskeyCancelled -> "The sign-in was cancelled."
        else -> "The sign-in did not work. ${error.message}"
    }
}
