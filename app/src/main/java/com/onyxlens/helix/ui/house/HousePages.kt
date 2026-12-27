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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onyxlens.helix.house.HousePageDocument
import com.onyxlens.helix.house.HousePageVariable
import com.onyxlens.helix.house.HouseTile
import com.onyxlens.helix.house.HouseViewModel
import com.onyxlens.helix.ui.parts.PanelPage
import com.onyxlens.helix.ui.theme.CornerLarge
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonVariant
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

private const val CAMERAS_IN_A_ROW = 2
private const val PICTURE_WIDTH = 16f
private const val PICTURE_HEIGHT = 9f
private const val PAGE_VAR_CHANNEL_CAPACITY = 64

private sealed interface PageLoadState {
    data object Loading : PageLoadState
    data class Loaded(
        val document: HousePageDocument,
        val variableUpdates: Flow<HousePageVariable>,
    ) : PageLoadState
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

@Composable
private fun LiveDriverPage(page: HouseTile.Page, house: HouseViewModel) {
    var reloadTick by remember(page.id) { mutableIntStateOf(0) }
    var state by remember(page.id, reloadTick) { mutableStateOf<PageLoadState>(PageLoadState.Loading) }

    LaunchedEffect(page.id, reloadTick) {
        runLiveDriverPageLoader(page.id, house) { next -> state = next }
    }

    when (val current = state) {
        PageLoadState.Loading ->
            HouseMessage("Loading ${page.name}", "Fetching page from the house.")
        is PageLoadState.Failed ->
            HouseMessage("Can't load ${page.name}", current.message) {
                HelixButton("Retry", { reloadTick++ }, variant = HelixButtonVariant.Secondary)
            }
        is PageLoadState.Loaded -> {
            val cmdErrors by house.pageCommandErrors.collectAsStateWithLifecycle()
            val cmdError = cmdErrors[page.id]
            Column(modifier = Modifier.fillMaxSize()) {
                if (cmdError != null) {
                    PageCommandErrorBanner(cmdError) { house.clearPageCommandError(page.id) }
                }
                HousePageWebView(
                    document = current.document,
                    onCommand = { cmd -> house.dispatchPageCommand(page.id, cmd) },
                    variableUpdates = current.variableUpdates,
                    onRendererGone = { state = PageLoadState.Failed("Page renderer stopped.") },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }
        }
    }
}

@Suppress("TooGenericExceptionCaught") // Shows a clean Retry screen for any bridge fetch failure.
private suspend fun runLiveDriverPageLoader(
    pageId: String,
    house: HouseViewModel,
    onState: (PageLoadState) -> Unit,
) = kotlinx.coroutines.coroutineScope {
    onState(PageLoadState.Loading)
    val updatesChannel = Channel<HousePageVariable>(PAGE_VAR_CHANNEL_CAPACITY, BufferOverflow.DROP_OLDEST)
    val preLoadVars = LinkedHashMap<String, String>()
    var loaded = false
    // Subscribe before loadPage so page_var frames arriving during the HTTP fetch are never dropped.
    val collector = launch(start = CoroutineStart.UNDISPATCHED) {
        house.pageVariables(pageId).collect { update ->
            if (!loaded) {
                preLoadVars[update.name] = update.value
            } else {
                updatesChannel.trySend(update)
            }
        }
    }
    try {
        val doc = house.loadPage(pageId)
        val merged = if (preLoadVars.isEmpty()) doc else doc.copy(variables = doc.variables + preLoadVars)
        loaded = true
        onState(PageLoadState.Loaded(merged, updatesChannel.receiveAsFlow()))
        awaitCancellation()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        onState(PageLoadState.Failed(e.message ?: "The house did not return this page."))
    } finally {
        collector.cancel()
        updatesChannel.close()
    }
}

@Composable
private fun PageCommandErrorBanner(message: String, onDismiss: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.weight(1f),
        )
        HelixButton("Dismiss", onDismiss, variant = HelixButtonVariant.Secondary)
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
