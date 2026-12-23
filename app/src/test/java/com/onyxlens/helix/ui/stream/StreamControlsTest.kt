package com.onyxlens.helix.ui.stream

import com.onyxlens.helix.core.model.ClipboardSource
import com.onyxlens.helix.core.model.ClipboardSyncState
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamTransportMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamControlsTest {
    private fun state(status: StreamConnectionStatus, transport: StreamTransportMode) =
        StreamConnectionState(status = status, activeTransport = transport)

    @Test
    fun directStreamShowsKeysClipboardAndDisconnect() {
        val v = streamControlsVisibility(state(StreamConnectionStatus.Connected, StreamTransportMode.DIRECT_UDP))
        assertEquals(StreamControlsVisibility(keys = true, clipboard = true, disconnect = true), v)
    }

    @Test
    fun tailnetStreamShowsKeysClipboardAndDisconnect() {
        val v = streamControlsVisibility(state(StreamConnectionStatus.Connected, StreamTransportMode.TAILNET))
        assertEquals(StreamControlsVisibility(keys = true, clipboard = true, disconnect = true), v)
    }

    @Test
    fun nothingShowsWhileNotStreamingOrInArtemis() {
        assertFalse(streamControlsVisibility(state(StreamConnectionStatus.Connecting, StreamTransportMode.DIRECT_UDP)).any)
        assertFalse(streamControlsVisibility(state(StreamConnectionStatus.Disconnected, StreamTransportMode.AUTO)).any)
        assertFalse(streamControlsVisibility(state(StreamConnectionStatus.Connected, StreamTransportMode.EXTERNAL_NATIVE)).any)
        assertFalse(isInAppStreaming(state(StreamConnectionStatus.Connected, StreamTransportMode.EXTERNAL_NATIVE)))
        assertTrue(isInAppStreaming(state(StreamConnectionStatus.Connected, StreamTransportMode.TAILNET)))
    }

    @Test
    fun anotherPcCannotBePickedFromConnectUntilTheStreamEnds() {
        val direct = StreamTransportMode.DIRECT_UDP
        val underWay = StreamConnectionStatus.entries.filter { isStreamUnderWay(state(it, direct)) }
        assertEquals(
            setOf(
                StreamConnectionStatus.Connecting,
                StreamConnectionStatus.Pairing,
                StreamConnectionStatus.Reconnecting,
                StreamConnectionStatus.Connected,
            ),
            underWay.toSet(),
        )
        assertFalse(isStreamUnderWay(state(StreamConnectionStatus.Connected, StreamTransportMode.EXTERNAL_NATIVE)))
    }

    @Test
    fun keysMenuHasTheFourEntriesInOrder() {
        assertEquals(
            listOf("Win", "Alt+Tab", "Ctrl+Shift+Esc", "Keyboard"),
            keysMenuEntries(keyboardShown = false).map { it.label },
        )
        assertEquals("Hide keyboard", keysMenuEntries(keyboardShown = true).last().label)
        assertEquals(KeysAction.KEYBOARD, keysMenuEntries(false).last().action)
    }

    @Test
    fun clipboardMenuHasCopyThenSend() {
        assertEquals(listOf("Copy from PC", "Send to PC"), clipboardMenuEntries().map { it.label })
    }

    @Test
    fun clipboardStatusPrefersErrorThenDirection() {
        assertNull(clipboardStatusLine(ClipboardSyncState()))
        assertEquals(
            ClipboardStatusLine("Local clipboard is empty", true),
            clipboardStatusLine(ClipboardSyncState(lastError = "Local clipboard is empty", lastSyncEpochMs = 5L)),
        )
        assertEquals(
            ClipboardStatusLine("Copied from PC", false),
            clipboardStatusLine(ClipboardSyncState(lastSource = ClipboardSource.HOST_REMOTE, lastSyncEpochMs = 5L)),
        )
        assertEquals(
            ClipboardStatusLine("Sent to PC", false),
            clipboardStatusLine(ClipboardSyncState(lastSource = ClipboardSource.ANDROID, lastSyncEpochMs = 5L)),
        )
    }
}
