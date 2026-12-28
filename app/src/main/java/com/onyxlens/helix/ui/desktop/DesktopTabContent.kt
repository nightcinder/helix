@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import com.onyxlens.helix.ui.tree.ContentTab
import com.onyxlens.helix.ui.tree.TabEnv

/** The content of a Tree desktop tab; a session closed elsewhere closes its tab once. */
@Composable
fun DesktopTabContent(tab: ContentTab, env: TabEnv) {
    val viewModel = env.desktop
    if (viewModel == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Desktop is not available in this window.", color = HelixTextSecondary)
        }
        return
    }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val session = state.session(tab.hostId)
    if (session == null) {
        LaunchedEffect(tab.id) { env.onCloseTab(tab) }
        return
    }
    LaunchedEffect(tab.hostId) {
        tab.hostId?.let(viewModel::activate)
    }
    DesktopSessionContent(
        session = session,
        onClose = { env.onCloseTab(tab) },
        onRetry = { viewModel.retry(session.hostId) },
        onReload = { viewModel.reload(session.hostId) },
        onSignInAgain = { viewModel.signInAgain(session.hostId) },
        onRendererGone = viewModel::rendererDied,
        onPageFailed = viewModel::pageFailed,
        modifier = Modifier.fillMaxSize(),
    )
}
