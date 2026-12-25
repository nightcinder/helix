package com.onyxlens.helix.ui.spotify

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.net.toUri
import com.onyxlens.helix.spotify.AndroidLocalSessionSource
import com.onyxlens.helix.spotify.SpotifyViewModel

/** Provided by MainActivity; null when Spotify is unavailable (e.g. detached panel windows). */
val LocalSpotifyViewModel = staticCompositionLocalOf<SpotifyViewModel?> { null }

internal fun openNotificationAccessSettings(context: Context) {
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

internal fun openBrowser(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** The page of Spotify in the store, or its web page on a device without one. */
internal fun openSpotifyInStore(context: Context) {
    val page = "details?id=${AndroidLocalSessionSource.SPOTIFY_PACKAGE}"
    val opened = runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, "market://$page".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
    if (opened.isFailure) openBrowser(context, "https://play.google.com/store/apps/$page")
}

internal fun openSpotifyApp(context: Context) {
    runCatching {
        val launch = context.packageManager.getLaunchIntentForPackage(AndroidLocalSessionSource.SPOTIFY_PACKAGE)
            ?: Intent(Intent.ACTION_VIEW, "spotify:".toUri()).setPackage(AndroidLocalSessionSource.SPOTIFY_PACKAGE)
        context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
