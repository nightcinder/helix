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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onyxlens.helix.house.HousePageDocument
import com.onyxlens.helix.house.HouseTile
import com.onyxlens.helix.house.HouseViewModel
import com.onyxlens.helix.ui.parts.PanelPage
import com.onyxlens.helix.ui.theme.CornerLarge
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonVariant
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import kotlinx.coroutines.CancellationException

private const val CAMERAS_IN_A_ROW = 2
private const val PICTURE_WIDTH = 16f
private const val PICTURE_HEIGHT = 9f

private sealed interface PageLoadState {
    data object Loading : PageLoadState
    data class Loaded(val document: HousePageDocument) : PageLoadState
    data class Failed(val message: String) : PageLoadState
}

/** A page inside the window: cameras placeholder, live driver WebView when supported, or not-connected notice. */
@Composable
internal fun HousePage(page: HouseTile.Page, house: HouseViewModel, onBack: () -> Unit) {
    PanelPage(page.name, onBack) {
        when {
            page.cameras.isNotEmpty() -> Cameras(page.cameras)
            house.hasPageSource && page.hasWebPage -> LiveDriverPage(page, house)
            else -> HouseMessage("This page is not connected yet", "It opens here once this app can show it.")
        }
    }
}

@Suppress("TooGenericExceptionCaught") // Shows a clean Retry screen for any bridge fetch failure.
@Composable
private fun LiveDriverPage(page: HouseTile.Page, house: HouseViewModel) {
    var reloadTick by remember(page.id) { mutableIntStateOf(0) }
    var state by remember(page.id, reloadTick) { mutableStateOf<PageLoadState>(PageLoadState.Loading) }

    LaunchedEffect(page.id, reloadTick) {
        state = PageLoadState.Loading
        state = try {
            PageLoadState.Loaded(house.loadPage(page.id))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PageLoadState.Failed(e.message ?: "The house did not return this page.")
        }
    }

    when (val current = state) {
        PageLoadState.Loading ->
            HouseMessage("Loading ${page.name}", "Fetching page from the house.")
        is PageLoadState.Failed ->
            HouseMessage("Can't load ${page.name}", current.message) {
                HelixButton("Retry", { reloadTick++ }, variant = HelixButtonVariant.Secondary)
            }
        is PageLoadState.Loaded -> {
            val updates = remember(house, page.id) { house.pageVariables(page.id) }
            val cmdErrors by house.pageCommandErrors.collectAsStateWithLifecycle()
            val cmdError = cmdErrors[page.id]
            Column(modifier = Modifier.fillMaxSize()) {
                if (cmdError != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            cmdError.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f),
                        )
                        HelixButton(
                            "Dismiss",
                            { house.clearPageCommandError(page.id) },
                            variant = HelixButtonVariant.Secondary,
                        )
                    }
                }
                HousePageWebView(
                    document = current.document,
                    onCommand = { cmd -> house.dispatchPageCommand(page.id, cmd) },
                    variableUpdates = updates,
                    onRendererGone = { state = PageLoadState.Failed("Page renderer stopped.") },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }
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
