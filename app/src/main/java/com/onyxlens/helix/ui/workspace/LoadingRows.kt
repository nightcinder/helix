@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.workspace

import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.ui.theme.CornerSmall
import com.onyxlens.helix.ui.theme.HelixControl
import com.onyxlens.helix.ui.theme.rememberReducedMotion

/** A bar where text is about to be. */
@Composable
internal fun Placeholder(width: Dp) {
    val pulse = if (rememberReducedMotion()) {
        null
    } else {
        rememberInfiniteTransition(label = "wait").animateFloat(
            initialValue = 0.35f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(durationMillis = 1200), RepeatMode.Reverse),
            label = "wait",
        )
    }
    Box(
        modifier = Modifier
            .size(width, 12.dp)
            .graphicsLayer { alpha = pulse?.value ?: 1f }
            .background(HelixControl, RoundedCornerShape(CornerSmall / 2)),
    )
}

@Composable
internal fun LoadingRows() {
    Column(
        modifier = Modifier.semantics { contentDescription = "Loading" },
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        listOf(150.dp, 118.dp, 92.dp, 64.dp).forEach { width ->
            Row(
                modifier = Modifier.fillMaxWidth().height(56.dp).tile().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) { Placeholder(width) }
        }
    }
}
