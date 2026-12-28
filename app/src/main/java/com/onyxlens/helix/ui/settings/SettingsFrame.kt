@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.ui.panels.ErrorBanner
import com.onyxlens.helix.ui.parts.RailDetail
import com.onyxlens.helix.ui.parts.RailItem
import com.onyxlens.helix.ui.parts.TwoPaneMinWidth
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixPanel
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary

/**
 * The list of pages, the page that is picked, and the question before something typed is lost. [about] is the line
 * under the title of a page, [onClose] is null where Settings are a tab, which has its own way out. [problem] is why a
 * save or a refresh failed; it stands here wherever no outer banner is on screen: the glasses, the windows of their
 * own, Tree Full Space with the Tree panel hidden, and the full-space centre panel while it is hidden.
 */
@Composable
internal fun SettingsFrame(
    state: SettingsState,
    items: List<RailItem<SettingsSection>>,
    about: (SettingsSection) -> String?,
    problem: String?,
    onDismissProblem: () -> Unit,
    onClose: (() -> Unit)?,
    modifier: Modifier = Modifier,
    page: @Composable ColumnScope.(SettingsSection) -> Unit,
) = BoxWithConstraints(modifier = modifier.fillMaxSize().background(HelixPanel)) {
    val narrow = maxWidth < TwoPaneMinWidth
    val onlyList = narrow && !state.pageOpen
    Column(modifier = Modifier.fillMaxSize()) {
        state.question?.let {
            Box(modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp)) { Question(it, state) }
        }
        problem?.let { ErrorBanner(it, onDismissProblem) }
        if (onlyList) {
            PageTitle("Settings", null, onClose, Modifier.padding(start = 16.dp, top = 8.dp, end = 4.dp))
        }
        RailDetail(
            items = items,
            // The list alone is a list of ways to go, so none of them is where the user is.
            selected = state.section.takeUnless { onlyList },
            onSelect = state::open,
            detailOpen = state.pageOpen,
            onDetailOpenChange = { state.pageOpen = it },
            backLabel = "All settings",
            modifier = Modifier.weight(1f),
        ) {
            val section = state.section
            key(section) {
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    PageTitle(section.label, about(section), onClose)
                    page(section)
                }
            }
        }
    }
    // The last one, so that Back answers the question before it leaves a page.
    BackHandler(enabled = state.question != null, onBack = state::stay)
    // A question nobody sees must not be waiting: Back or a press on Sign out has to bring it up again.
    DisposableEffect(state) { onDispose(state::stay) }
}

@Composable
private fun PageTitle(title: String, about: String?, onClose: (() -> Unit)?, modifier: Modifier = Modifier) {
    Row(modifier = modifier) {
        Column(modifier = Modifier.weight(1f).padding(top = 8.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.headlineSmall,
                color = HelixText,
                modifier = Modifier.semantics { heading() },
            )
            if (about != null) Text(about, style = MaterialTheme.typography.bodyMedium, color = HelixTextSecondary)
        }
        if (onClose != null) {
            IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
                Icon(HelixIcons.Close, contentDescription = "Close settings", tint = HelixTextSecondary)
            }
        }
    }
}

@Composable
private fun Question(question: SettingsQuestion, state: SettingsState) = when (question) {
    SettingsQuestion.LEAVE -> QuestionTile(
        question = "Leave without saving?",
        detail = "What you typed is not saved yet.",
        answer = "Leave",
        onAnswer = state::agree,
        onCancel = state::stay,
        cancel = "Keep editing",
    )
    SettingsQuestion.SIGN_OUT -> QuestionTile(
        question = "Sign out of Helix?",
        detail = "This ends the stream and closes the terminals. Text that is not saved is lost, in every window.",
        answer = "Sign out",
        onAnswer = state::agree,
        onCancel = state::stay,
    )
}
