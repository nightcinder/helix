@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.house

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.house.HouseTile
import com.onyxlens.helix.ui.parts.PanelPage
import com.onyxlens.helix.ui.theme.CornerLarge
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary

private const val CAMERAS_IN_A_ROW = 2
private const val PICTURE_WIDTH = 16f
private const val PICTURE_HEIGHT = 9f

/** A page inside the window. Nothing brings its content into this app yet, and it says so. */
@Composable
internal fun HousePage(page: HouseTile.Page, onBack: () -> Unit) {
    PanelPage(page.name, onBack) {
        if (page.cameras.isEmpty()) {
            HouseMessage("This page is not connected yet", "It opens here once this app can show it.")
        } else {
            Cameras(page.cameras)
        }
    }
}

@Composable
private fun Cameras(names: List<String>) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        names.chunked(CAMERAS_IN_A_ROW).forEach { row ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                row.forEach { CameraPicture(it, Modifier.weight(1f)) }
                repeat(CAMERAS_IN_A_ROW - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun CameraPicture(name: String, modifier: Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(PICTURE_WIDTH / PICTURE_HEIGHT)
                .clip(RoundedCornerShape(CornerLarge))
                .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "Not connected yet",
                style = MaterialTheme.typography.bodyMedium,
                color = HelixTextSecondary,
                textAlign = TextAlign.Center,
            )
        }
        Text(name, style = MaterialTheme.typography.bodyLarge, color = HelixText)
    }
}
