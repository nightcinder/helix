@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.parts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.ui.theme.CornerMedium
import com.onyxlens.helix.ui.theme.HelixIcons

/** A field that shows one of a few values and opens a [HelixMenu] to pick another. [menu] gets a way to close it. */
@Composable
fun HelixPicker(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    menu: @Composable ColumnScope.(close: () -> Unit) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(CornerMedium)
    Box(modifier = modifier) {
        // Only the look of a field: the box over it takes the press, so no keyboard and no text cursor.
        OutlinedTextField(
            value = value,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            enabled = enabled,
            label = { Text(label) },
            textStyle = MaterialTheme.typography.bodyLarge,
            trailingIcon = { Icon(HelixIcons.ChevronDown, contentDescription = null, modifier = Modifier.size(20.dp)) },
            shape = shape,
            modifier = Modifier.fillMaxWidth().focusProperties { canFocus = false }.clearAndSetSemantics {},
        )
        Box(
            modifier = Modifier
                .matchParentSize()
                .clip(shape)
                .clickable(enabled = enabled, role = Role.DropdownList) { open = true }
                .semantics {
                    contentDescription = label
                    stateDescription = value
                },
        )
        HelixMenu(expanded = open && enabled, onDismiss = { open = false }) { menu { open = false } }
    }
}
