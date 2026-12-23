package com.onyxlens.helix.ui.monitoring

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.onyxlens.helix.ui.theme.HelixError
import com.onyxlens.helix.ui.theme.HelixWarning
import com.onyxlens.helix.ui.theme.ShapeFull

/**
 * Compact alert counter pill for spatial Orbiters, navigation rails, and toolbar icons.
 * Hides cleanly when [count] <= 0.
 */
@Composable
fun AlertCountBadge(
    count: Int,
    hasCritical: Boolean,
    modifier: Modifier = Modifier,
) {
    if (count <= 0) return

    val label = if (count > 99) "99+" else count.toString()
    val containerColor = if (hasCritical) HelixError else HelixWarning
    val contentColor = if (hasCritical) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onTertiary
    val accessibilityText = if (hasCritical) {
        "$count active alerts, critical severity present"
    } else {
        "$count active alerts"
    }

    Surface(
        modifier = modifier
            .defaultMinSize(minWidth = 20.dp, minHeight = 18.dp)
            .semantics { contentDescription = accessibilityText },
        shape = ShapeFull,
        color = containerColor,
        contentColor = contentColor,
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.SemiBold,
                lineHeight = 16.sp,
            ),
            color = contentColor,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}
