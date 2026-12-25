package com.onyxlens.helix.ui.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.core.model.AuthentikConfig
import com.onyxlens.helix.ui.settings.OpeningTile
import com.onyxlens.helix.ui.settings.ProblemNote
import com.onyxlens.helix.ui.settings.ServersPage
import com.onyxlens.helix.ui.settings.SettingsState
import com.onyxlens.helix.ui.settings.serverAddresses
import com.onyxlens.helix.ui.settings.serversSummary
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonSize
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixText

private val ColumnWidth = 480.dp

/**
 * What Helix shows while nobody is signed in. The servers are the page from Settings; they are open by themselves only
 * while an address that Helix needs is missing.
 */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
fun AuthScreen(
    config: AuthentikConfig,
    isLoading: Boolean,
    errorMessage: String?,
    onSignIn: () -> Unit,
    onSaveServers: (AuthentikConfig) -> Unit,
    modifier: Modifier = Modifier,
) {
    val incomplete = config.termixBaseUrl.isBlank() || config.authentikBaseUrl.isBlank()
    var pressed by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val serversOpen = pressed ?: incomplete
    // Not the settings of the window: those are closed and emptied by a sign-out.
    val typed = rememberSaveable(saver = SettingsState.Saver) { SettingsState() }
    LaunchedEffect(config) { typed.settle(serverAddresses(config)) }
    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .widthIn(max = ColumnWidth)
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 48.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    "Helix",
                    style = MaterialTheme.typography.headlineMedium,
                    color = HelixText,
                    modifier = Modifier.semantics { heading() },
                )
                if (errorMessage != null) ProblemNote(errorMessage)
                HelixButton(
                    label = "Sign in with passkey",
                    onClick = onSignIn,
                    modifier = Modifier.fillMaxWidth(),
                    size = HelixButtonSize.Large,
                    icon = HelixIcons.Key,
                    enabled = !incomplete,
                    pending = isLoading,
                )
                OpeningTile("Servers", serversSummary(config), open = serversOpen) { pressed = !serversOpen }
                if (serversOpen) ServersPage(typed, config, onSaveServers)
            }
        }
    }
}
