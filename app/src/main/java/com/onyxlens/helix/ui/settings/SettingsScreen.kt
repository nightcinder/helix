package com.onyxlens.helix.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.core.model.AuthentikConfig
import com.onyxlens.helix.spotify.SpotifyViewModel
import com.onyxlens.helix.ui.spotify.LocalSpotifyViewModel
import com.onyxlens.helix.ui.parts.aboveKeyboard
import com.onyxlens.helix.ui.theme.CornerLarge
import com.onyxlens.helix.ui.theme.HelixAction
import com.onyxlens.helix.ui.theme.HelixControl
import com.onyxlens.helix.ui.theme.HelixEdge
import com.onyxlens.helix.ui.theme.HelixError
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixOnAction
import com.onyxlens.helix.ui.theme.HelixPanel
import com.onyxlens.helix.ui.theme.HelixTextStrong
import com.onyxlens.helix.ui.theme.helixItem
import com.onyxlens.helix.ui.theme.helixItemColors

private val CardShape = RoundedCornerShape(CornerLarge)
private val RowHeight = 48.dp
private val NavWidth = 236.dp
/** Below this width the nav and page no longer fit side by side (a 236dp nav leaves ~100dp on a phone). */
private val CompactWidth = 600.dp

private fun SettingsSection.icon(): ImageVector = when (this) {
    SettingsSection.MEDIA -> HelixIcons.Media
    SettingsSection.STREAM -> HelixIcons.Cast
    SettingsSection.TERMINAL -> HelixIcons.Terminal
    SettingsSection.SERVERS -> HelixIcons.Server
    SettingsSection.ACCOUNT -> HelixIcons.Account
    SettingsSection.ABOUT -> HelixIcons.Info
}

/**
 * Settings: a left navigation (Media, Stream, Terminal, Servers, Account, About) and one page per section.
 * Replaces the old sign-in screen that used to be appended to the session panel.
 */
@Composable
fun SettingsScreen(
    state: SettingsState,
    sessionState: AuthSessionState,
    isLoading: Boolean,
    errorMessage: String?,
    onSilentRefresh: () -> Unit,
    onSignOut: () -> Unit,
    onUpdateConfig: (AuthentikConfig) -> Unit,
    /** Null where Settings are a tab, which has its own way out. */
    onClose: (() -> Unit)?,
    modifier: Modifier = Modifier,
    spotifyViewModel: SpotifyViewModel? = LocalSpotifyViewModel.current,
) {
    val selected = state.section
    // Advanced (About) is owned here so Spotify "Set up" can land on About with the client-id field visible.
    var advancedOpen by rememberSaveable { mutableStateOf(false) }
    // Phone widths: the section list and the page are two steps (list drills into a page) instead of side by side.
    val pageOpen = state.pageOpen
    BoxWithConstraints(
        modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).aboveKeyboard(),
    ) {
        val compact = maxWidth < CompactWidth
        BackHandler(enabled = compact && pageOpen) { state.pageOpen = false }
        if (compact && !pageOpen) {
            SettingsNav(
                selected = selected,
                onSelect = { state.open(it) },
                onClose = onClose,
                fillWidth = true,
            )
            return@BoxWithConstraints
        }
        Row(modifier = Modifier.fillMaxSize()) {
            if (!compact) SettingsNav(selected, onSelect = { state.open(it) }, onClose = onClose)
            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(if (compact) 16.dp else 24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    if (compact) {
                        IconButton(onClick = { state.pageOpen = false }, modifier = Modifier.size(RowHeight)) {
                            Icon(HelixIcons.Back, contentDescription = "Back to settings sections")
                        }
                    }
                    Text(
                        selected.label,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    errorMessage?.let { Text(it, fontSize = 14.sp, color = HelixError) }
                    when (selected) {
                        SettingsSection.MEDIA -> MediaPage(
                            spotifyViewModel,
                            onOpenAdvanced = { advancedOpen = true; state.open(SettingsSection.ABOUT) },
                        )
                        SettingsSection.STREAM -> StreamPage()
                        SettingsSection.TERMINAL -> TerminalPage(sessionState, onUpdateConfig)
                        SettingsSection.SERVERS -> ServersPage(sessionState, onUpdateConfig)
                        SettingsSection.ACCOUNT -> AccountPage(sessionState, isLoading, onSignOut, onSilentRefresh)
                        SettingsSection.ABOUT -> AboutPage(
                            spotifyViewModel,
                            advancedOpen = advancedOpen,
                            onAdvancedOpenChange = { advancedOpen = it },
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
}

@Composable
private fun SettingsNav(
    selected: SettingsSection,
    onSelect: (SettingsSection) -> Unit,
    onClose: (() -> Unit)?,
    fillWidth: Boolean = false,
) {
    Column(
        modifier = (if (fillWidth) Modifier.fillMaxWidth() else Modifier.width(NavWidth))
            .fillMaxHeight()
            .background(HelixPanel)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (onClose != null) Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            IconButton(onClick = onClose, modifier = Modifier.size(RowHeight)) {
                Icon(HelixIcons.Close, contentDescription = "Close settings")
            }
        }
        SettingsSection.entries.forEach { section ->
            val isSelected = section == selected
            val colors = helixItemColors(isSelected)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(RowHeight)
                    .helixItem(colors, RoundedCornerShape(CornerLarge))
                    .selectable(selected = isSelected, role = Role.Tab, onClick = { onSelect(section) })
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    section.icon(),
                    contentDescription = null,
                    tint = colors.secondary,
                    modifier = Modifier.size(22.dp),
                )
                Text(
                    section.label,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.content,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Shared building blocks
// ---------------------------------------------------------------------------------------------

@Composable
internal fun SettingsCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = CardShape,
        border = HelixEdge.Tile,
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
internal fun CardTitle(text: String) =
    Text(text, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)

@Composable
internal fun BodyText(text: String, modifier: Modifier = Modifier) =
    Text(text, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)

/** One media source: icon tile, name, a plain status line and one clear action. [extra] holds source-specific fields. */
@Composable
internal fun SourceCard(
    icon: ImageVector,
    name: String,
    card: CardState,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    actionEnabled: Boolean = true,
    extra: @Composable ColumnScope.() -> Unit = {},
) {
    SettingsCard(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(
                modifier = Modifier.size(52.dp).clip(RoundedCornerShape(CornerLarge)).background(HelixControl),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, contentDescription = null, tint = HelixTextStrong, modifier = Modifier.size(28.dp)) }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                CardTitle(name)
                BodyText(card.status)
            }
            val quiet = card.action == CardAction.SIGN_OUT || card.action == CardAction.CANCEL
            if (quiet) {
                OutlinedButton(
                    onClick = onAction,
                    enabled = actionEnabled,
                    shape = RoundedCornerShape(CornerLarge),
                    modifier = Modifier.defaultMinSize(minHeight = RowHeight),
                ) { Text(card.action.label, fontSize = 14.sp) }
            } else {
                Button(
                    onClick = onAction,
                    enabled = actionEnabled,
                    shape = RoundedCornerShape(CornerLarge),
                    colors = ButtonDefaults.buttonColors(containerColor = HelixAction, contentColor = HelixOnAction),
                    modifier = Modifier.defaultMinSize(minHeight = RowHeight),
                ) { Text(card.action.label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
            }
        }
        extra()
    }
}

@Composable
internal fun UrlField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label, fontSize = 14.sp) },
        textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp),
        singleLine = true,
        enabled = enabled,
        shape = RoundedCornerShape(CornerLarge),
        modifier = modifier.fillMaxWidth(),
    )
}
