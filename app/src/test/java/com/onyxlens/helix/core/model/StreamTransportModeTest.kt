package com.onyxlens.helix.core.model

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamTransportModeTest {

    @Test
    fun removedAndUnknownTransportModesDecodeAsAuto() {
        for (raw in listOf("EXTERNAL_NATIVE", "UNKNOWN_MODE", "")) {
            assertEquals(StreamTransportMode.AUTO, Json.decodeFromString<StreamTransportMode>("\"$raw\""))
            val config = Json.decodeFromString<StreamConfig>("""{"transportMode":"$raw"}""")
            assertEquals(StreamTransportMode.AUTO, config.transportMode)
            val state = Json.decodeFromString<StreamConnectionState>("""{"activeTransport":"$raw"}""")
            assertEquals(StreamTransportMode.AUTO, state.activeTransport)
            val telemetry = Json.decodeFromString<StreamTelemetry>("""{"activeTransport":"$raw"}""")
            assertEquals(StreamTransportMode.AUTO, telemetry.activeTransport)
        }
    }

    @Test
    fun knownTransportModesRoundTrip() {
        for (mode in StreamTransportMode.entries) {
            val encoded = Json.encodeToString(mode)
            assertEquals("\"${mode.name}\"", encoded)
            assertEquals(mode, Json.decodeFromString<StreamTransportMode>(encoded))
        }
        assertFalse(StreamTransportMode.AUTO.inApp)
        assertTrue(StreamTransportMode.DIRECT_UDP.inApp)
        assertTrue(StreamTransportMode.TAILNET.inApp)
    }

    @Test(expected = SerializationException::class)
    fun nonStringTransportModeStillFails() {
        Json.decodeFromString<StreamTransportMode>("123")
    }
}
