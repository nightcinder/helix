@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.workspace

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.onyxlens.helix.ui.parts.PanelPage
import com.onyxlens.helix.ui.parts.aboveKeyboard
import com.onyxlens.helix.ui.state.EditorStatus
import com.onyxlens.helix.ui.state.WorkspacePage
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.theme.HelixAction
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonSize
import com.onyxlens.helix.ui.theme.HelixButtonVariant
import com.onyxlens.helix.ui.theme.HelixError
import com.onyxlens.helix.ui.theme.HelixHeader
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import com.onyxlens.helix.ui.theme.HelixTextStrong
import com.onyxlens.helix.ui.theme.HelixWarning

private val CodeStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontSize = 14.sp,
    lineHeight = 24.sp,
    color = HelixTextStrong,
)

@Composable
internal fun WorkspacePageContent(page: WorkspacePage, viewModel: WorkspaceViewModel) {
    PanelPage(title = page.title, onBack = viewModel.pages::close, modifier = Modifier.aboveKeyboard()) {
        when (page) {
            is WorkspacePage.Logs -> LogsPage(page, viewModel.pages::retry)
            is WorkspacePage.Editor -> EditorPage(page, viewModel)
        }
    }
}

@Composable
private fun ColumnScope.LogsPage(page: WorkspacePage.Logs, onRetry: () -> Unit) {
    val text = page.text
    if (text == null) {
        PageWait(page.error?.let { "Could not read the logs. $it" }, onRetry)
        return
    }
    val scroll = rememberScrollState()
    // The end of a log is what someone opens it for.
    LaunchedEffect(scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    SelectionContainer(modifier = Modifier.weight(1f).fillMaxWidth()) {
        Text(
            text.ifBlank { "This container has not logged anything." },
            style = CodeStyle,
            modifier = Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 24.dp, vertical = 16.dp),
        )
    }
}

/** Still reading, or why it could not be read. */
@Composable
private fun ColumnScope.PageWait(error: String?, onRetry: () -> Unit) {
    Box(modifier = Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
        if (error == null) {
            CircularProgressIndicator(color = HelixTextSecondary)
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(error, style = MaterialTheme.typography.bodyLarge, color = HelixTextStrong)
                HelixButton("Try again", onRetry, variant = HelixButtonVariant.Secondary)
            }
        }
    }
}

@Composable
private fun ColumnScope.EditorPage(page: WorkspacePage.Editor, viewModel: WorkspaceViewModel) {
    if (page.savedText == null) {
        val failed = page.status as? EditorStatus.Failed
        PageWait(failed?.let { "Could not read ${page.title}. ${it.message}" }, viewModel.pages::retry)
        return
    }
    // The field owns the text while it is typed in; the view model keeps a copy that outlives the field.
    var text by remember { mutableStateOf(page.draft) }
    val field = remember { Any() }
    // Typed in another window. Its own text comes back later than it is typed, so that is never copied.
    LaunchedEffect(page.draft, page.typedIn) { if (page.typedIn !== field) text = page.draft }
    BasicTextField(
        value = text,
        onValueChange = {
            text = it
            viewModel.pages.edit(it, field)
        },
        readOnly = page.readOnly,
        textStyle = CodeStyle,
        cursorBrush = SolidColor(HelixAction),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 16.dp)
            .semantics { contentDescription = "Contents of ${page.title}" },
    )
    EditorBar(page, viewModel)
}

@Composable
private fun EditorBar(page: WorkspacePage.Editor, viewModel: WorkspaceViewModel) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(HelixHeader)
            .heightIn(min = 64.dp)
            .padding(start = 24.dp, top = 8.dp, end = 12.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val line = editorLine(page)
        Text(
            line.text,
            style = MaterialTheme.typography.bodyMedium,
            color = when (line.tone) {
                Tone.NORMAL -> HelixTextSecondary
                Tone.WARNING -> HelixWarning
                Tone.ERROR -> HelixError
            },
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
        )
        when {
            page.askDiscard -> {
                BarButton("Keep editing", viewModel.pages::keepEditing, HelixButtonVariant.Tertiary)
                BarButton("Discard", viewModel.pages::discard, HelixButtonVariant.DestructiveConfirm)
            }
            page.readOnly || page.saving -> Unit
            else -> {
                val compose = page.target is WorkspacePage.Target.Compose
                if (page.dirty) BarButton("Save", { viewModel.pages.save() }, HelixButtonVariant.Secondary)
                // After a save that was not applied, applying is still open.
                val notApplied = page.dirty || page.status is EditorStatus.Saved || page.status is EditorStatus.Failed
                if (compose && notApplied) {
                    val label = if (page.dirty) "Save and apply" else "Apply"
                    BarButton(label, { viewModel.pages.save(apply = true) }, HelixButtonVariant.Primary)
                }
            }
        }
    }
}

@Composable
private fun BarButton(label: String, onClick: () -> Unit, variant: HelixButtonVariant) {
    HelixButton(label, onClick, variant = variant, size = HelixButtonSize.Medium)
}

/** The words beside the buttons under an open file. */
internal fun editorLine(page: WorkspacePage.Editor): Line = when {
    page.askDiscard -> Line("Discard your changes?")
    page.locked == WorkspacePage.Locked.CUT_SHORT ->
        Line("This file is too long to edit here. Only the start is shown.", Tone.WARNING)
    page.locked == WorkspacePage.Locked.NOT_TEXT ->
        Line("This file is not plain text, so it can only be read here.", Tone.WARNING)
    else -> when (val status = page.status) {
        is EditorStatus.Failed -> Line(status.message, Tone.ERROR)
        EditorStatus.Saving -> Line("Saving")
        EditorStatus.Applying -> Line("Saved. Applying it now")
        EditorStatus.Applied -> Line("Saved and applied to ${page.title}")
        EditorStatus.Saved -> Line("Saved")
        EditorStatus.Idle -> Line(if (page.dirty) "Not saved yet" else "No changes")
    }
}
