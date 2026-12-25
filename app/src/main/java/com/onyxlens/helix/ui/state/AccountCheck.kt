package com.onyxlens.helix.ui.state

import androidx.compose.runtime.Immutable
import com.onyxlens.helix.core.auth.AuthManager
import com.onyxlens.helix.core.model.AuthError
import com.onyxlens.helix.core.model.AuthPhase
import kotlinx.coroutines.CancellationException

/** "Check again" on the account page: under way, or the answer to it. */
@Immutable
data class AccountCheck(
    val running: Boolean = false,
    /** Null when Termix did not say. */
    val keyUnlocked: Boolean? = null,
    val problem: String? = null,
)

/** Renews the cookies of the services, then asks Termix about the terminal key. */
internal suspend fun AuthManager.checkAccount(): AccountCheck {
    val wasSignedIn = sessionState.value.isAuthenticated
    return catchNonCancel { refreshOutpostCookies(force = true) }.fold(
        onSuccess = {
            if (wasSignedIn && !sessionState.value.isAuthenticated) AccountCheck(problem = NO_REASON) else checkKey()
        },
        onFailure = { AccountCheck(problem = it.message ?: NO_REASON) },
    )
}

private suspend fun AuthManager.checkKey(): AccountCheck = catchNonCancel { checkDataStatus() }.fold(
    onSuccess = { AccountCheck(keyUnlocked = it.isDekUnlocked && !it.isDataExpired) },
    onFailure = { error ->
        // Termix answers this question with an error when the key is locked.
        val locked = AuthError.isDataExpiredBody(error.message)
        if (locked) AccountCheck(keyUnlocked = false) else AccountCheck(problem = error.message ?: NO_REASON)
    },
)

private suspend inline fun <T> catchNonCancel(block: () -> Result<T>): Result<T> =
    runCatching(block).fold(
        onSuccess = { it },
        onFailure = {
            if (it is CancellationException) throw it
            Result.failure(it)
        },
    )

/** What is left of a check when the sign-in goes from [before] to [now]: an answer is about the sign-in it asked. */
internal fun AccountCheck.after(before: AuthPhase, now: AuthPhase): AccountCheck? =
    takeIf { now == before || ((running || problem != null) && now == AuthPhase.ERROR) }

private const val NO_REASON = "The server gave no reason."
