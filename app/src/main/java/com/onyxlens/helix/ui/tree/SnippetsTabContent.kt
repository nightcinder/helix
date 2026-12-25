package com.onyxlens.helix.ui.tree

import androidx.compose.runtime.Composable
import com.onyxlens.helix.ui.snippets.SnippetsScreen

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
internal fun SnippetsTabContent(env: TabEnv) {
    SnippetsScreen(
        state = env.dashboard.snippets,
        snippets = env.dashboardState.snippets,
        hosts = env.dashboardState.hosts,
        firstHostId = env.dashboardState.selectedHost?.id,
        run = env.dashboardState.snippetRun,
        onExecuteSnippet = env.dashboard::executeSnippet,
        onDismissOutput = env.dashboard::clearSnippetOutput,
    )
}
