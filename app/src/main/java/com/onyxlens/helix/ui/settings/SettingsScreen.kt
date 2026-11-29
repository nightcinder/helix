package com.onyxlens.helix.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onyxlens.helix.BuildConfig
import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.core.model.AuthentikConfig
import com.onyxlens.helix.core.model.SiteConfig
import com.onyxlens.helix.spotify.SpotifyAuthState
import com.onyxlens.helix.spotify.SpotifyViewModel
import com.onyxlens.helix.ui.auth.CockpitLayoutCard
import com.onyxlens.helix.ui.auth.DekStatusRow
import com.onyxlens.helix.ui.auth.HostStatusRow
import com.onyxlens.helix.ui.auth.LocalBiometricLockManager
import com.onyxlens.helix.ui.auth.SessionLockCard
import com.onyxlens.helix.ui.layout.CockpitLayoutMode
import com.onyxlens.helix.ui.layout.LocalCockpitLayoutManager
import com.onyxlens.helix.ui.spotify.LocalSpotifyViewModel
import com.onyxlens.helix.ui.spotify.NotConfiguredCard
import com.onyxlens.helix.ui.spotify.openBrowser
import com.onyxlens.helix.ui.spotify.openNotificationAccessSettings
import com.onyxlens.helix.ui.theme.CyanPrimary
import com.onyxlens.helix.ui.theme.OnCyanPrimary
import com.onyxlens.helix.ui.theme.RoseError
import com.onyxlens.helix.ui.theme.CornerLarge

private val CardShape = RoundedCornerShape(CornerLarge)
private val RowHeight = 48.dp
private val NavWidth = 236.dp
/** Below this width the nav and page no longer fit side by side (a 236dp nav leaves ~100dp on a phone). */
private val CompactWidth = 600.dp

private fun SettingsSection.icon(): ImageVector = when (this) {
    SettingsSection.MEDIA -> Icons.Default.PlayCircle
    SettingsSection.STREAM -> Icons.Default.Cast
    SettingsSection.TERMINAL -> Icons.Default.Terminal
    SettingsSection.SERVERS -> Icons.Default.Dns
    SettingsSection.ACCOUNT -> Icons.Default.AccountCircle
    SettingsSection.ABOUT -> Icons.Default.Info
}

/**
 * Settings: a left navigation (Media, Stream, Terminal, Servers, Account, About) and one page per section.
 * Replaces the old sign-in screen that used to be appended to the session panel.
 */
@Composable
fun SettingsScreen(
    sessionState: AuthSessionState,
    isLoading: Boolean,
    errorMessage: String?,
    onSilentRefresh: () -> Unit,
    onSignOut: () -> Unit,
    onUpdateConfig: (AuthentikConfig) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    spotifyViewModel: SpotifyViewModel? = LocalSpotifyViewModel.current,
) {
    var selected by rememberSaveable { mutableStateOf(SettingsSection.MEDIA) }
    // Advanced (About) is owned here so Spotify "Set up" can land on About with the client-id field visible.
    var advancedOpen by rememberSaveable { mutableStateOf(false) }
    // Phone widths: the section list and the page are two steps (list drills into a page) instead of side by side.
    var pageOpen by rememberSaveable { mutableStateOf(false) }
    BoxWithConstraints(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val compact = maxWidth < CompactWidth
        BackHandler(enabled = compact && pageOpen) { pageOpen = false }
        if (compact && !pageOpen) {
            SettingsNav(
                selected = selected,
                onSelect = { selected = it; pageOpen = true },
                onClose = onClose,
                fillWidth = true,
            )
            return@BoxWithConstraints
        }
        Row(modifier = Modifier.fillMaxSize()) {
            if (!compact) SettingsNav(selected = selected, onSelect = { selected = it }, onClose = onClose)
            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(if (compact) 16.dp else 24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    if (compact) {
                        IconButton(onClick = { pageOpen = false }, modifier = Modifier.size(RowHeight)) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to settings sections")
                        }
                    }
                    Text(selected.label, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                    errorMessage?.let { Text(it, fontSize = 14.sp, color = RoseError) }
                    when (selected) {
                        SettingsSection.MEDIA -> MediaPage(
                            spotifyViewModel,
                            onOpenAdvanced = { advancedOpen = true; selected = SettingsSection.ABOUT },
                        )
                        SettingsSection.STREAM -> StreamPage(sessionState, onUpdateConfig)
                        SettingsSection.TERMINAL -> TerminalPage(sessionState, onUpdateConfig)
                        SettingsSection.SERVERS -> ServersPage(sessionState, onUpdateConfig)
                        SettingsSection.ACCOUNT -> AccountPage(sessionState, onSignOut)
                        SettingsSection.ABOUT -> AboutPage(
                            sessionState, spotifyViewModel, isLoading, onSilentRefresh,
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
    onClose: () -> Unit,
    fillWidth: Boolean = false,
) {
    Column(
        modifier = (if (fillWidth) Modifier.fillMaxWidth() else Modifier.width(NavWidth))
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose, modifier = Modifier.size(RowHeight)) {
                Icon(Icons.Default.Close, contentDescription = "Close settings")
            }
        }
        SettingsSection.entries.forEach { section ->
            val isSelected = section == selected
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(RowHeight)
                    .clip(RoundedCornerShape(CornerLarge))
                    .background(if (isSelected) CyanPrimary.copy(alpha = 0.16f) else Color.Transparent)
                    .selectable(selected = isSelected, role = Role.Tab, onClick = { onSelect(section) })
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    section.icon(),
                    contentDescription = null,
                    tint = if (isSelected) CyanPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
                Text(
                    section.label,
                    fontSize = 16.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isSelected) CyanPrimary else MaterialTheme.colorScheme.onSurface,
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
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = CardShape,
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
internal fun CardTitle(text: String) = Text(text, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)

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
                modifier = Modifier.size(52.dp).clip(RoundedCornerShape(CornerLarge)).background(CyanPrimary.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, contentDescription = null, tint = CyanPrimary, modifier = Modifier.size(28.dp)) }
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
                    colors = ButtonDefaults.buttonColors(containerColor = CyanPrimary, contentColor = OnCyanPrimary),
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
