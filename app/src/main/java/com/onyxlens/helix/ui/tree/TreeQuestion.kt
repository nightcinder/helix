package com.onyxlens.helix.ui.tree

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.ui.theme.CornerMedium
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonVariant
import com.onyxlens.helix.ui.theme.HelixTextStrong
import com.onyxlens.helix.ui.theme.HelixTile
import com.onyxlens.helix.ui.theme.helixItem
import com.onyxlens.helix.ui.theme.helixItemColors

/** Asks once, in the list. The buttons are under the sentence and start at the left, away from the row's own. */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
internal fun TreeQuestion(node: TreeNode, action: NodeAction, onConfirm: () -> Unit, onCancel: () -> Unit) {
    BackHandler(onBack = onCancel)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 4.dp)
            .helixItem(helixItemColors(selected = false, idleContainer = HelixTile), RoundedCornerShape(CornerMedium))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            confirmationMessage(node),
            style = MaterialTheme.typography.bodyMedium,
            color = HelixTextStrong,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HelixButton("Cancel", onCancel, variant = HelixButtonVariant.Secondary)
            HelixButton(actionLabel(node, action), onConfirm, variant = HelixButtonVariant.DestructiveConfirm)
        }
    }
}
