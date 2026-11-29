package com.onyxlens.helix.auth

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CryptoStoreMigrationTest {

    @Test
    fun purgesLegacyPlexJellyfinAndLiveTvKeysWhileKeepingOtherKeysIntact() = runTest {
        val store = InMemoryCryptoStore()
        val legacyKeys = listOf(
            "media.plex.token",
            "media.plex.clientId",
            "media.plex.urlOverride",
            "media.plex.server",
            "media.jellyfin.token",
            "media.jellyfin.userId",
            "media.jellyfin.deviceId",
            "media.jellyfin.baseUrl",
            "plex.token",
            "jellyfin.token",
            "media.livetv.playlistUrl",
        )
        legacyKeys.forEachIndexed { idx, key -> store.putString(key, "legacy-$idx") }

        val preserved = mapOf(
            "termix_tokens_v1" to "jwt-payload",
            "termix_config_v1" to "cfg-payload",
            "auth_cookies_v1" to "cookie-payload",
            "spotify.access" to "sp-access",
            "spotify.refresh" to "sp-refresh",
            "nv.private_key" to "nv-key",
        )
        preserved.forEach { (k, v) -> store.putString(k, v) }

        migrateLegacyMediaKeys(store)

        legacyKeys.forEach { key ->
            assertNull("Expected legacy key $key to be removed", store.getString(key))
        }
        assertEquals("true", store.getString(LEGACY_MEDIA_MIGRATED_KEY))
        preserved.forEach { (k, v) ->
            assertEquals("Expected non-legacy key $k to remain intact", v, store.getString(k))
        }
    }

    @Test
    fun runsOnlyOnceWhenMigratedFlagIsSet() = runTest {
        val store = InMemoryCryptoStore()
        store.putString("media.plex.token", "old-token")
        store.putString("termix_tokens_v1", "keep-me")

        migrateLegacyMediaKeys(store)

        assertNull(store.getString("media.plex.token"))
        assertEquals("true", store.getString(LEGACY_MEDIA_MIGRATED_KEY))

        // Simulate a key written after migration: a second call must not re-run cleanup.
        store.putString("media.plex.token", "post-migration-sentinel")
        migrateLegacyMediaKeys(store)

        assertEquals("post-migration-sentinel", store.getString("media.plex.token"))
        assertEquals("keep-me", store.getString("termix_tokens_v1"))
    }

    @Test
    fun freshStoreSetsMigratedFlagWithoutTouchingExistingKeys() = runTest {
        val store = InMemoryCryptoStore()
        store.putString("spotify.refresh", "keep-spotify")

        migrateLegacyMediaKeys(store)

        assertEquals("true", store.getString(LEGACY_MEDIA_MIGRATED_KEY))
        assertEquals("keep-spotify", store.getString("spotify.refresh"))
    }
}
