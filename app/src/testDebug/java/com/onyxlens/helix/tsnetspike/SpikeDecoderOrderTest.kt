package com.onyxlens.helix.tsnetspike

import org.junit.Assert.assertEquals
import org.junit.Test

class SpikeDecoderOrderTest {
    @Test
    fun prefersHardwareDecoderForNegotiatedMime() {
        val matched = orderedVideoDecoders(
            mime = "video/hevc",
            codecs = listOf(softwareHevc, hardwareAvc, hardwareHevc),
        )

        assertEquals(listOf(hardwareHevc.name, softwareHevc.name), matched.map { it.name })
    }

    @Test
    fun fallsBackToSoftwareForNegotiatedMime() {
        val matched = orderedVideoDecoders("video/hevc", listOf(softwareHevc, hardwareAvc))

        assertEquals(listOf(softwareHevc.name), matched.map { it.name })
    }

    @Test
    fun preservesPlatformOrderWithinRank() {
        val alternate = hardwareHevc.copy(name = "c2.vendor.alternate.decoder")
        val matched = orderedVideoDecoders("video/hevc", listOf(alternate, softwareHevc, hardwareHevc))

        assertEquals(listOf(alternate.name, hardwareHevc.name, softwareHevc.name), matched.map { it.name })
    }

    private companion object {
        val softwareHevc = SpikeDecoder("c2.android.hevc.decoder", "video/hevc", hardware = false, softwareOnly = true)
        val hardwareAvc = SpikeDecoder("c2.vendor.avc.decoder", "video/avc", hardware = true, softwareOnly = false)
        val hardwareHevc = SpikeDecoder("c2.vendor.hevc.decoder", "video/hevc", hardware = true, softwareOnly = false)
    }
}
