@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.ui.theme.CornerLarge
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonVariant
import com.onyxlens.helix.ui.theme.HelixError
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import com.onyxlens.helix.ui.theme.HelixTextStrong
import com.onyxlens.helix.ui.theme.HelixTile
import com.onyxlens.helix.ui.theme.helixItem
import com.onyxlens.helix.ui.theme.helixItemColors

private val TileHeight = 56.dp
private val RowHeight = 48.dp

/** Under this a sentence and a button beside it are both squeezed, so the button goes under the sentence. */
private val ButtonBesideMinWidth = 320.dp

/** The fill and the edge under everything that is more than a line of text. */
internal fun Modifier.settingsTile(selected: Boolean = false): Modifier =
    helixItem(helixItemColors(selected, idleContainer = HelixTile), RoundedCornerShape(CornerLarge))

/** A setting with its state in words and, at most, one button. */
@Composable
internal fun SettingsTile(
    title: String,
    note: String? = null,
    noteColor: Color = HelixTextSecondary,
    button: (@Composable () -> Unit)? = null,
) = BoxWithConstraints(Modifier.fillMaxWidth().settingsTile()) {
    if (button != null && maxWidth < ButtonBesideMinWidth) {
        Column(modifier = Modifier.padding(start = 16.dp, top = 8.dp, end = 8.dp, bottom = 8.dp)) {
            TileText(title, note, noteColor)
            button()
        }
    } else {
        Row(
            modifier = Modifier
                .heightIn(min = TileHeight)
                .padding(start = 16.dp, top = 4.dp, end = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TileText(title, note, noteColor, Modifier.weight(1f))
            button?.invoke()
        }
    }
}

@Composable
private fun TileText(title: String, note: String?, noteColor: Color, modifier: Modifier = Modifier) {
    Column(modifier = modifier.padding(vertical = 4.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge, color = HelixText)
        if (note != null) Text(note, style = MaterialTheme.typography.bodyMedium, color = noteColor)
    }
}

/** The whole tile is the switch. */
@Composable
internal fun SwitchTile(title: String, note: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .settingsTile()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = TileHeight)
            .padding(start = 16.dp, top = 4.dp, end = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TileText(title, note, HelixTextSecondary, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** A tile that shows more under it when it is pressed. */
@Composable
internal fun OpeningTile(title: String, note: String, open: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .settingsTile()
            .clickable(role = Role.Button, onClickLabel = if (open) "Close" else "Open", onClick = onClick)
            .heightIn(min = TileHeight)
            .padding(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TileText(title, note, HelixTextSecondary, Modifier.weight(1f))
        Icon(
            if (open) HelixIcons.ChevronUp else HelixIcons.ChevronDown,
            contentDescription = null,
            tint = HelixTextSecondary,
            modifier = Modifier.size(20.dp),
        )
    }
}

/** One of several under each other. */
@Composable
internal fun OptionRow(title: String, note: String?, selected: Boolean, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .helixItem(helixItemColors(selected), RoundedCornerShape(CornerLarge))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = RowHeight)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.Center,
    ) { TileText(title, note, HelixTextSecondary) }
}

/** Something that can only be read. */
@Composable
internal fun FactRow(name: String, value: String, valueColor: Color = HelixTextStrong) {
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(name, style = MaterialTheme.typography.bodyLarge, color = HelixTextSecondary)
        Text(value, style = MaterialTheme.typography.bodyLarge, color = valueColor)
    }
}

@Composable
internal fun GroupTitle(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = HelixTextSecondary)

/** A sentence about what is above or below it. It is read out when it changes. */
@Composable
internal fun SettingsNote(text: String, color: Color = HelixTextSecondary) = Text(
    text,
    style = MaterialTheme.typography.bodyMedium,
    color = color,
    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
)

/** A question in the place of what it is about. Cancel comes first, so a double press does not answer it. */
@Composable
internal fun QuestionTile(
    question: String,
    detail: String,
    answer: String,
    onAnswer: () -> Unit,
    onCancel: () -> Unit,
    cancel: String = "Cancel",
) = Column(
    modifier = Modifier.fillMaxWidth().settingsTile().padding(start = 16.dp, top = 8.dp, end = 8.dp, bottom = 8.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    TileText(question, detail, HelixTextSecondary)
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HelixButton(cancel, onCancel, variant = HelixButtonVariant.Secondary)
        HelixButton(answer, onAnswer, variant = HelixButtonVariant.DestructiveConfirm)
    }
}

@Composable
internal fun ProblemNote(text: String) = SettingsNote(text, HelixError)
