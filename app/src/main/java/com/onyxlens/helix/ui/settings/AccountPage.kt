@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.settings

import androidx.compose.runtime.Composable
import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.tailnet.TailnetStatus
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonVariant

/** Settings opens only for somebody who is signed in. */
@Composable
internal fun AccountPage(
    state: SettingsState,
    auth: AuthSessionState,
    tailnet: TailnetStatus?,
    viewModel: DashboardViewModel,
) {
    SignedInAs(auth.username, asking = state.question == SettingsQuestion.SIGN_OUT) {
        state.askToSignOut(viewModel::signOut)
    }
    FactRow("Sign-in service", connectionWord(auth.authentikStatus.state))
    FactRow("Termix", connectionWord(auth.termixStatus.state))
    FactRow("Terminal key", terminalKeyWord(auth))
    if (tailnet != null) FactRow("Tailscale", tailscaleWord(tailnet))
    HelixButton("Refresh session", viewModel::silentRefresh, variant = HelixButtonVariant.Secondary)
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
