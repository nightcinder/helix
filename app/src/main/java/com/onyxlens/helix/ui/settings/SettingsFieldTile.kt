@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.ui.theme.HelixAction
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonSize
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary

private val FieldHeight = 64.dp

/** The whole tile is the field. [problem] stands under it, next to what it is about. */
@Composable
internal fun FieldTile(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    problem: String? = null,
    empty: String = "Not set",
    keyboard: KeyboardType = KeyboardType.Uri,
) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    BasicTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = HelixText),
        cursorBrush = SolidColor(HelixAction),
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = keyboard,
            imeAction = ImeAction.Done,
        ),
        modifier = Modifier.fillMaxWidth().semantics {
            contentDescription = label
            if (problem != null) error(problem)
        },
        decorationBox = { field ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .settingsTile()
                    .heightIn(min = FieldHeight)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(label, style = MaterialTheme.typography.bodyMedium, color = HelixTextSecondary)
                Box {
                    if (value.isEmpty()) {
                        Text(
                            empty,
                            style = MaterialTheme.typography.bodyLarge,
                            color = HelixTextSecondary,
                            maxLines = 1,
                        )
                    }
                    field()
                }
            }
        },
    )
    if (problem != null) ProblemNote(problem)
}

/** Under the fields. [saved] is true once what was typed here has been stored. */
@Composable
internal fun SaveRow(unsaved: Boolean, saved: Boolean, onSave: () -> Unit) {
    if (!unsaved) {
        if (saved) SettingsNote("Saved")
        return
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        HelixButton("Save", onSave, size = HelixButtonSize.Medium)
        SettingsNote("Not saved yet")
    }
}
