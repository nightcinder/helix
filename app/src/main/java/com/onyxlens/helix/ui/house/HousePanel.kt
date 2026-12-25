@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.house

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary

/** False, as in every public build: no layout has a place for House. */
val LocalHouseEnabled = staticCompositionLocalOf { false }

/** The House window. It is the same one in every layout. */
@Composable
fun HousePanel(modifier: Modifier = Modifier) {
    HouseMessage(
        title = "House is not connected yet",
        detail = "The rooms show up here once this app can talk to the house.",
        modifier = modifier,
    )
}

/** One message in place of the whole window. */
@Composable
internal fun HouseMessage(
    title: String,
    detail: String,
    modifier: Modifier = Modifier,
    action: @Composable () -> Unit = {},
) {
    Column(
        modifier = modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    ) {
        Icon(HelixIcons.House, contentDescription = null, tint = HelixTextSecondary, modifier = Modifier.size(24.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, color = HelixText, textAlign = TextAlign.Center)
        Text(
            detail,
            style = MaterialTheme.typography.bodyLarge,
            color = HelixTextSecondary,
            textAlign = TextAlign.Center,
        )
        action()
    }
}
