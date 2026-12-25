@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.terminal

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.core.model.TerminalConnectionState
import com.onyxlens.helix.core.model.TerminalTabState
import com.onyxlens.helix.ui.theme.CornerLarge
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonVariant
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import com.onyxlens.helix.ui.theme.HelixTile
import com.onyxlens.helix.ui.theme.helixItem
import com.onyxlens.helix.ui.theme.helixItemColors
import kotlinx.coroutines.delay

/** After this a connection that is still being made says that nobody has answered. */
internal const val SLOW_CONNECT_MS = 15_000L

private const val DETAIL_LINES = 3
private val NoticeGap = 12.dp
private val NoticePadding = 4.dp
private val NoticeHeight = 48.dp

/** True once [tab] has been connecting for longer than usual. */
@Composable
internal fun rememberSlowConnect(tab: TerminalTabState): Boolean {
    val connecting = tab.state == TerminalConnectionState.Connecting
    var slow by remember(tab.id, connecting) { mutableStateOf(false) }
    LaunchedEffect(tab.id, connecting) {
        if (!connecting) return@LaunchedEffect
        delay(SLOW_CONNECT_MS)
        slow = true
    }
    return slow
}

/** One row above the bar: what is wrong, what happens next, and the one thing to do. */
@Composable
internal fun TerminalNoticeRow(
    notice: TerminalNotice,
    onAction: (TerminalAction) -> Unit,
    compact: Boolean = false,
) {
    val spoken = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = PartSpace)
            .helixItem(helixItemColors(false, idleContainer = HelixTile), RoundedCornerShape(CornerLarge))
            .heightIn(min = NoticeHeight)
            .padding(start = 16.dp, end = 4.dp, top = NoticePadding, bottom = NoticePadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NoticeGap),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                notice.title,
                spoken,
                style = MaterialTheme.typography.bodyLarge,
                color = HelixText,
                maxLines = if (compact) 1 else Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
            )
            notice.detail?.let {
                Text(
                    it,
                    spoken,
                    style = MaterialTheme.typography.bodyMedium,
                    color = HelixTextSecondary,
                    maxLines = if (compact) 1 else DETAIL_LINES,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        notice.action?.let { action ->
            HelixButton(action.label, onClick = { onAction(action) }, variant = HelixButtonVariant.Secondary)
        }
    }
}

@Composable
internal fun TerminalLockedPage(notice: TerminalNotice, onAction: (TerminalAction) -> Unit, modifier: Modifier) {
    Column(
        modifier = modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    ) {
        Text(
            notice.title,
            style = MaterialTheme.typography.headlineMedium,
            color = HelixText,
            textAlign = TextAlign.Center,
        )
        notice.detail?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyLarge,
                color = HelixTextSecondary,
                textAlign = TextAlign.Center,
            )
        }
        notice.action?.let { action ->
            HelixButton(
                action.label,
                onClick = { onAction(action) },
                pending = notice.busy,
                modifier = Modifier.padding(top = 16.dp),
            )
        }
    }
}
