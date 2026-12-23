package com.onyxlens.helix.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * What a status dot can say. Forest green is up, amber needs attention, coral has failed. A dot is filled when the
 * state is known, and a hollow ring when it is unknown or there is no connection.
 */
enum class HelixStatus(val color: Color, val hollow: Boolean = false) {
    Healthy(HelixHealthy),
    Warning(HelixWarning),
    Error(HelixError),
    /** News, not a state: an image update, for example. */
    Info(HelixTextSecondary),
    Unknown(HelixTextSecondary, hollow = true),
}

/** The one 8dp status dot, for hosts, terminal tabs, containers and services. */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
fun HelixStatusDot(status: HelixStatus, modifier: Modifier = Modifier) {
    val shape = if (status.hollow) {
        Modifier.border(1.5.dp, status.color, CircleShape)
    } else {
        Modifier.background(status.color, CircleShape)
    }
    Box(modifier.size(8.dp).then(shape))
}
