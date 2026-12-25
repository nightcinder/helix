package com.onyxlens.helix.ui.tailnet

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onyxlens.helix.tailnet.TailnetStatus
import kotlinx.coroutines.flow.StateFlow

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
internal fun TailnetLoginPrompt(status: StateFlow<TailnetStatus>) {
    val node by status.collectAsStateWithLifecycle()
    val url = node.loginUrl
    if (url.isBlank() || node.quiet) return
    val context = LocalContext.current
    var browserMissing by remember(url) { mutableStateOf(false) }
    var dismissed by remember(url, node.loginRequests) { mutableStateOf(false) }
    if (dismissed) return
    AlertDialog(
        onDismissRequest = { dismissed = true },
        title = { Text("Sign in to Tailscale") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (browserMissing) "No browser is available to sign in."
                    else "Continue in your browser to connect Helix to your tailnet.",
                )
                Text(url)
            }
        },
        dismissButton = {
            TextButton(onClick = { dismissed = true }) { Text("Later") }
        },
        confirmButton = {
            TextButton(onClick = {
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                } catch (_: ActivityNotFoundException) {
                    browserMissing = true
                }
            }) { Text("Open sign-in") }
        },
    )
}
