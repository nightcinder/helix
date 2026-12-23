package com.onyxlens.helix.ui.theme

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier

/**
 * Choice chip in the shared selected state ([helixItemColors]). FilterChip reports the selection to accessibility
 * services.
 */
@Composable
fun HelixFilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    val idle = helixItemColors(selected = false, idleContainer = HelixTile)
    val picked = helixItemColors(selected = true)
    val interaction = remember { MutableInteractionSource() }
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = label,
        interactionSource = interaction,
        modifier = modifier.pressScale(interaction),
        leadingIcon = leadingIcon,
        shape = RoundedCornerShape(CornerMedium),
        colors = FilterChipDefaults.filterChipColors(
            containerColor = idle.container,
            labelColor = idle.content,
            iconColor = idle.secondary,
            selectedContainerColor = picked.container,
            selectedLabelColor = picked.content,
            selectedLeadingIconColor = picked.secondary,
        ),
        border = if (selected) picked.edge else idle.edge,
    )
}
