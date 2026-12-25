package com.onyxlens.helix.house

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first

private val Context.houseDataStore: DataStore<Preferences> by preferencesDataStore(name = "house_prefs")

/** Remembers which room was open last. */
interface HouseRoomStore {
    suspend fun read(): String?
    suspend fun write(roomId: String)
}

/** A room that cannot be read or written is not worth a message: the window opens at the first room then. */
class DataStoreHouseRoomStore(private val preferences: DataStore<Preferences>) : HouseRoomStore {
    constructor(context: Context) : this(context.applicationContext.houseDataStore)

    override suspend fun read(): String? =
        preferences.data.catch { emit(emptyPreferences()) }.first()[KEY_ROOM]

    override suspend fun write(roomId: String) {
        runCatching { preferences.edit { it[KEY_ROOM] = roomId } }
    }

    private companion object {
        val KEY_ROOM = stringPreferencesKey("last_room")
    }
}
