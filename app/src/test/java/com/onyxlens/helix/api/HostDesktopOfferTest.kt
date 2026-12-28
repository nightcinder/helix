package com.onyxlens.helix.api

import com.onyxlens.helix.core.model.TermixHost
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostDesktopOfferTest {
    private fun host(json: String): TermixHost =
        DefaultTermixJson.decodeFromString(TermixHost.serializer(), json)

    @Test
    fun pluginReportsSelkiesOn_hostOffersDesktop() {
        val host = host(
            """{"id":9,"name":"box","ip":"192.0.2.9","pluginSettings":{"selkies":{"enableSelkies":true}}}""",
        )
        assertTrue(host.offersDesktop)
    }

    @Test
    fun selkiesTurnedOffOrAnotherPlugin_doesNotOfferDesktop() {
        assertFalse(host("""{"id":9,"pluginSettings":{"selkies":{"enableSelkies":false}}}""").offersDesktop)
        assertFalse(host("""{"id":9,"pluginSettings":{"docker":{"enableDocker":true}}}""").offersDesktop)
        assertFalse(host("""{"id":9,"pluginSettings":{}}""").offersDesktop)
    }

    @Test
    fun oldTermixWithoutPluginSettings_doesNotOfferDesktop() {
        val host = host("""{"id":4,"name":"old","ip":"192.0.2.4","status":"ONLINE"}""")
        assertFalse(host.offersDesktop)
    }

    @Test
    fun missingFlagOrNullSection_isNotTrue() {
        assertFalse(host("""{"id":9,"pluginSettings":{"selkies":{}}}""").offersDesktop)
        assertFalse(host("""{"id":9,"pluginSettings":{"selkies":null}}""").offersDesktop)
        assertFalse(host("""{"id":9,"pluginSettings":null}""").offersDesktop)
    }
}
