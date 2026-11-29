package com.onyxlens.helix.spotify

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first

private val Context.spotifyPrefsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "spotify_prefs",
)

interface SpotifyPreferencesStore {
    suspend fun readPauseOnVideoStart(): Boolean
    suspend fun writePauseOnVideoStart(enabled: Boolean)
}

/** Persists Spotify playback preferences using Preferences DataStore. */
class DataStoreSpotifyPreferencesStore(
    private val context: Context,
) : SpotifyPreferencesStore {
    override suspend fun readPauseOnVideoStart(): Boolean {
        val prefs = runCatching {
            context.spotifyPrefsDataStore.data
                .catch { emit(emptyPreferences()) }
                .first()
        }.getOrNull() ?: return DEFAULT_PAUSE_ON_VIDEO_START
        return prefs[KEY_PAUSE_ON_VIDEO_START] ?: DEFAULT_PAUSE_ON_VIDEO_START
    }

    override suspend fun writePauseOnVideoStart(enabled: Boolean) {
        runCatching {
            context.spotifyPrefsDataStore.edit { mutable ->
                mutable[KEY_PAUSE_ON_VIDEO_START] = enabled
            }
        }
    }

    companion object {
        const val DEFAULT_PAUSE_ON_VIDEO_START = true
        val KEY_PAUSE_ON_VIDEO_START = booleanPreferencesKey("pause_on_video_start")
    }
}
