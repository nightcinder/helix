package com.onyxlens.helix.ui.state

import android.annotation.SuppressLint
import android.content.Context

/**
 * Durable high-water mark for detached window ids and close-request sequences. It survives process death, so a
 * fresh process allocates ids past every id any earlier process allocated or saved.
 */
internal interface DetachedWindowIdStore {
    fun readHighWaterMark(): Long
    fun writeHighWaterMark(value: Long)
}

/** In-memory store used as the default and by allocator tests that model separate processes. */
internal class InMemoryDetachedWindowIdStore(initialHighWaterMark: Long = 0L) : DetachedWindowIdStore {
    private var highWaterMark = initialHighWaterMark

    @Synchronized
    override fun readHighWaterMark(): Long = highWaterMark

    @Synchronized
    override fun writeHighWaterMark(value: Long) {
        if (value > highWaterMark) highWaterMark = value
    }
}

/** Shared Preferences store committed synchronously before an id is handed out. */
internal class SharedPreferencesDetachedWindowIdStore(context: Context) : DetachedWindowIdStore {
    private val prefs = context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    override fun readHighWaterMark(): Long = prefs.getLong(KEY_HIGH_WATER_MARK, 0L)

    @SuppressLint("ApplySharedPref") // The mark must be on disk before the id is handed out, so apply() is too late.
    override fun writeHighWaterMark(value: Long) {
        if (value <= readHighWaterMark()) return
        check(prefs.edit().putLong(KEY_HIGH_WATER_MARK, value).commit()) {
            "Could not persist detached window id high-water mark"
        }
    }

    private companion object {
        const val FILE_NAME = "helix_detached_window_ids"
        const val KEY_HIGH_WATER_MARK = "high_water_mark"
    }
}
