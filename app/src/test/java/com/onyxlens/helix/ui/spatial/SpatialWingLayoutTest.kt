package com.onyxlens.helix.ui.spatial

import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamResolution
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.core.spatial.SpatialPanelId
import com.onyxlens.helix.ui.state.defaultSpatialPanels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpatialWingLayoutTest {
    @Test
    fun wingsTurn15DegreesTowardTheViewer() {
        assertEquals(15f, WING_YAW_DEGREES, 0f)
    }

    @Test
    fun defaultPanelConfigMirrorsTheWingYaw() {
        val panels = defaultSpatialPanels()
        assertEquals(WING_YAW_DEGREES, panels.getValue(SpatialPanelId.LEFT_TERMINAL).yawDegrees, 0f)
        assertEquals(-WING_YAW_DEGREES, panels.getValue(SpatialPanelId.RIGHT_WORKSPACE).yawDegrees, 0f)
    }

    @Test
    fun withoutAStream_theCentreIsAsLargeAsAWing() {
        StreamResolution.entries.forEach {
            assertEquals(CentreSize(660, 680), centreSize(it, watching = false, streaming = false))
        }
    }

    @Test
    fun withAStream_theCentreHasTheSizeForItsResolution() {
        fun size(resolution: StreamResolution) = centreSize(resolution, watching = false, streaming = true)
        assertEquals(CentreSize(1248, 780), size(StreamResolution.WUXGA_1200P))
        assertEquals(CentreSize(1386, 780), size(StreamResolution.HD_1080P))
        assertEquals(CentreSize(1680, 780), size(StreamResolution.UWQHD_1440P))
    }

    @Test
    fun watchingAVideo_hasTheSameSizeWhateverTheStreamDoes() {
        listOf(false, true).forEach {
            val size = centreSize(StreamResolution.UWQHD_1440P, watching = true, streaming = it)
            assertEquals(CentreSize(1680, 945), size)
        }
    }

    /** How far the inner edge of a wing is from the middle of the centre panel. */
    private fun innerEdge(centreWidth: Int): Int = StreamResolution.UWQHD_1440P.spatialWingOffsetXDp(
        centerWidthDp = widthBetweenWingsDp(centreWidth),
        wingWidthDp = WING_WIDTH_DP,
    ) - WING_WIDTH_DP / 2

    @Test
    fun theWings_keepTheirDistanceAtEveryWidthOfTheCentre() {
        // As wide as a wing, on its way, set by hand, and large.
        listOf(660, 901, 1248, 1680, 2400).forEach { width ->
            assertEquals("at $width", 40, innerEdge(width) - width / 2)
        }
    }

    @Test
    fun whatStandsBeforeTheCentre_staysBetweenTheWings() {
        listOf(CENTRE_MIN_WIDTH_DP, 660, 1248).forEach { width ->
            assertTrue("at $width", SLOT_WIDTH_DP / 2 < innerEdge(width))
        }
    }

    @Test
    fun onlyAStreamWithAPictureHere_needsTheLargeCentre() {
        fun large(status: StreamConnectionStatus, transport: StreamTransportMode = StreamTransportMode.DIRECT_UDP) =
            needsStreamSize(StreamConnectionState(status = status, activeTransport = transport))
        assertTrue(large(StreamConnectionStatus.Connected))
        assertTrue(large(StreamConnectionStatus.Reconnecting))
        assertFalse(large(StreamConnectionStatus.Connecting))
        assertFalse(large(StreamConnectionStatus.Pairing))
        assertFalse(large(StreamConnectionStatus.Disconnected))
        assertFalse(large(StreamConnectionStatus.Connected, StreamTransportMode.AUTO))
    }

    @Test
    fun theUrxrStreamColumnStaysWideDuringAReconnect() {
        fun weight(status: StreamConnectionStatus, transport: StreamTransportMode = StreamTransportMode.DIRECT_UDP) =
            urxrStreamColumnWeight(needsStreamSize(StreamConnectionState(status = status, activeTransport = transport)))
        assertEquals(1.1f, weight(StreamConnectionStatus.Connecting), 0f)
        assertEquals(1.8f, weight(StreamConnectionStatus.Connected), 0f)
        assertEquals("a drop must not shrink the column twice", 1.8f, weight(StreamConnectionStatus.Reconnecting), 0f)
        assertEquals(
            "another window's reconnect is not ours",
            1.1f,
            weight(StreamConnectionStatus.Reconnecting, StreamTransportMode.AUTO),
            0f,
        )
        assertEquals(1.1f, weight(StreamConnectionStatus.Disconnected), 0f)
    }
}
