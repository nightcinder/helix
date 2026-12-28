@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.ui.cockpit.DockTouchTarget
import com.onyxlens.helix.ui.state.DesktopSession
import com.onyxlens.helix.ui.theme.CornerMedium
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonSize
import com.onyxlens.helix.ui.theme.HelixButtonVariant
import com.onyxlens.helix.ui.theme.HelixError
import com.onyxlens.helix.ui.theme.HelixPanel
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import com.onyxlens.helix.ui.theme.HelixTile
import com.onyxlens.helix.ui.theme.helixItem
import com.onyxlens.helix.ui.theme.helixItemColors

/** The full viewer for one desktop session in the main content area, with Close in every state. */
@Composable
fun DesktopSessionContent(
    session: DesktopSession,
    onClose: () -> Unit,
    onRetry: () -> Unit,
    onReload: () -> Unit,
    onSignInAgain: () -> Unit,
    onRendererGone: (Long, String) -> Unit,
    onPageFailed: (Long, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxSize()) {
        DesktopHeader(hostName = session.hostName, onClose = onClose)
        when (session) {
            is DesktopSession.Launching -> DesktopLaunching(session.hostName, Modifier.weight(1f))
            is DesktopSession.Failed -> DesktopFailed(session, onRetry, onReload, onSignInAgain, Modifier.weight(1f))
            is DesktopSession.Ready -> DesktopWebView(
                pageUrl = session.pageUrl,
                token = session.token,
                generation = session.generation,
                onRendererGone = { onRendererGone(session.hostId, session.token) },
                onPageFailed = { onPageFailed(session.hostId, session.token) },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun DesktopHeader(hostName: String, onClose: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .heightIn(min = DockTouchTarget),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "Desktop · $hostName",
            style = MaterialTheme.typography.titleMedium,
            color = HelixText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        HelixButton(
            label = "Close",
            onClick = onClose,
            variant = HelixButtonVariant.Secondary,
            size = HelixButtonSize.Medium,
        )
    }
}

@Composable
private fun DesktopLaunching(hostName: String, modifier: Modifier) {
    Box(
        modifier = modifier.fillMaxSize().helixItem(
            helixItemColors(false, idleContainer = HelixTile),
            RoundedCornerShape(CornerMedium),
        ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "Opening the desktop on $hostName",
            style = MaterialTheme.typography.bodyLarge,
            color = HelixTextSecondary,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun DesktopFailed(
    session: DesktopSession.Failed,
    onRetry: () -> Unit,
    onReload: () -> Unit,
    onSignInAgain: () -> Unit,
    modifier: Modifier,
) {
    val notice = desktopNotice(session.failure)
    Column(
        modifier = modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Text(
            notice.title,
            style = MaterialTheme.typography.headlineMedium,
            color = HelixError,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        Text(
            notice.detail,
            style = MaterialTheme.typography.bodyLarge,
            color = HelixTextSecondary,
            textAlign = TextAlign.Center,
        )
        HelixButton(
            label = notice.action.label,
            onClick = {
                when (notice.action) {
                    DesktopNoticeAction.RETRY -> onRetry()
                    DesktopNoticeAction.RELOAD -> onReload()
                    DesktopNoticeAction.SIGN_IN_AGAIN -> onSignInAgain()
                }
            },
            variant = HelixButtonVariant.Primary,
            size = HelixButtonSize.Medium,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}
