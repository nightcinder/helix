@file:Suppress("FunctionNaming", "MatchingDeclarationName") // Compose UI conventions.

package com.onyxlens.helix.ui.settings

import androidx.compose.runtime.Composable
import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.tailnet.TailnetStatus
import com.onyxlens.helix.ui.state.AccountCheck
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonVariant
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import com.onyxlens.helix.ui.theme.HelixWarning

/** What the account page shows. [signingIn] is true from the press on "Sign in again" on. */
internal data class AccountUi(val auth: AuthSessionState, val check: AccountCheck?, val signingIn: Boolean)

@Composable
internal fun AccountPage(state: SettingsState, ui: AccountUi, tailnet: TailnetStatus?, viewModel: DashboardViewModel) {
    val auth = ui.auth
    val signingIn = ui.signingIn || auth.isSigningIn
    val key = terminalKey(auth, ui.check)
    if (auth.isAuthenticated) {
        SignedInAs(auth.username, asking = state.question == SettingsQuestion.SIGN_OUT) {
            state.askToSignOut(viewModel::signOut)
        }
    } else {
        // Only in a window of its own; the main window shows the sign-in then.
        SettingsTile("Not signed in", "Sign in in the main window of Helix")
        return
    }
    FactRow("Sign-in service", connectionWord(auth.authentikStatus.state))
    FactRow("Termix", connectionWord(auth.termixStatus.state))
    if (signingIn || needsSignIn(auth, key)) {
        SignInAgain(locked = key == TerminalKey.LOCKED, signingIn, onSignIn = viewModel::signInAgain)
    } else {
        FactRow("Terminal key", key.word)
    }
    accountProblem(auth, ui.check)?.takeIf { !signingIn }?.let { ProblemNote(it) }
    if (tailnet != null) FactRow("Tailscale", tailscaleWord(tailnet))
    CheckAgain(ui.check, enabled = !signingIn, onCheck = viewModel::checkAccount)
}

/** While [asking] the question has a button with the same name. */
@Composable
private fun SignedInAs(username: String?, asking: Boolean, onSignOut: () -> Unit) {
    val button: @Composable () -> Unit = {
        HelixButton("Sign out", onSignOut, variant = HelixButtonVariant.Destructive)
    }
    SettingsTile(
        title = username?.let { "Signed in as $it" } ?: "Signed in",
        note = "Stays signed in",
        button = button.takeIf { !asking },
    )
}

@Composable
private fun SignInAgain(locked: Boolean, signingIn: Boolean, onSignIn: () -> Unit) {
    SettingsTile(
        title = if (locked) "Terminal key" else "Sign-in",
        note = when {
            signingIn -> "Signing in"
            locked -> "Locked, so terminals stay closed"
            else -> "Helix is not signed in everywhere"
        },
        noteColor = if (signingIn) HelixTextSecondary else HelixWarning,
    ) {
        HelixButton("Sign in again", onSignIn, variant = HelixButtonVariant.Secondary, pending = signingIn)
    }
}

@Composable
private fun CheckAgain(check: AccountCheck?, enabled: Boolean, onCheck: () -> Unit) {
    val running = check?.running == true
    HelixButton(
        label = if (running) "Checking" else "Check again",
        onClick = onCheck,
        variant = HelixButtonVariant.Secondary,
        enabled = enabled,
        pending = running,
    )
}
