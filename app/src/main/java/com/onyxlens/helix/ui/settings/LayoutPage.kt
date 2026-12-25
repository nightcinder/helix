@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.ui.layout.CockpitLayoutMode
import com.onyxlens.helix.ui.theme.CornerSmall
import com.onyxlens.helix.ui.theme.HelixControl
import com.onyxlens.helix.ui.theme.HelixOutline
import com.onyxlens.helix.ui.theme.HelixText

internal val CockpitLayoutMode.label: String
    get() = when (this) {
        CockpitLayoutMode.PANELS -> "Panels"
        CockpitLayoutMode.TREE -> "Tree"
    }

@Composable
internal fun LayoutPage(mode: CockpitLayoutMode, onPick: (CockpitLayoutMode) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CockpitLayoutMode.entries.forEach { option ->
            Column(
                modifier = Modifier
                    .weight(1f)
                    .settingsTile(selected = option == mode)
                    .selectable(
                        selected = option == mode,
                        role = Role.RadioButton,
                        onClick = { if (option != mode) onPick(option) },
                    )
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().height(96.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) { if (option == CockpitLayoutMode.PANELS) PanelsPicture() else TreePicture() }
                Text(
                    option.label,
                    style = MaterialTheme.typography.bodyLarge,
                    color = HelixText,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
        }
    }
    SettingsNote("Streams and terminal sessions stay open when you switch.")
}

/** A dock over the middle one of three panels. */
@Composable
private fun RowScope.PanelsPicture() {
    Block(Modifier.weight(1f).height(56.dp))
    Column(
        modifier = Modifier.weight(2f).fillMaxHeight(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Block(Modifier.fillMaxWidth().height(12.dp), HelixOutline)
        Block(Modifier.fillMaxWidth().weight(1f), HelixOutline)
    }
    Block(Modifier.weight(1f).height(56.dp))
}

/** A list beside one wide area with a bar of tabs. */
@Composable
private fun RowScope.TreePicture() {
    Block(Modifier.weight(1f).fillMaxHeight())
    Column(
        modifier = Modifier.weight(2f).fillMaxHeight(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Block(Modifier.fillMaxWidth().height(12.dp), HelixOutline)
        Block(Modifier.fillMaxWidth().weight(1f))
    }
}

@Composable
private fun Block(modifier: Modifier, color: Color = HelixControl) =
    Box(modifier.background(color, RoundedCornerShape(CornerSmall)))
