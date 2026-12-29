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
    fun nothingShowsWhileNothingStreamsInHelix() {
        assertFalse(streamControlsVisibility(state(StreamConnectionStatus.Connecting, StreamTransportMode.DIRECT_UDP)).any)
        assertFalse(streamControlsVisibility(state(StreamConnectionStatus.Disconnected, StreamTransportMode.AUTO)).any)
        assertFalse(streamControlsVisibility(state(StreamConnectionStatus.Connected, StreamTransportMode.AUTO)).any)
        assertFalse(isInAppStreaming(state(StreamConnectionStatus.Connected, StreamTransportMode.AUTO)))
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
        assertFalse(isStreamUnderWay(state(StreamConnectionStatus.Connected, StreamTransportMode.AUTO)))
    }

    @Test
    fun keysMenuHasTheFourEntriesInOrder() {
        assertEquals(
            listOf("Keyboard", "Windows key", "Alt + Tab", "Ctrl + Shift + Esc"),
            keysMenuEntries(keyboardShown = false).map { it.label },
        )
        assertEquals("Hide keyboard", keysMenuEntries(keyboardShown = true).first().label)
        assertEquals(KeysAction.KEYBOARD, keysMenuEntries(false).first().action)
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
            ClipboardStatusLine("Copied from PC just now", false),
            clipboardStatusLine(ClipboardSyncState(lastSource = ClipboardSource.HOST_REMOTE, lastSyncEpochMs = 5L)),
        )
        assertEquals(
            ClipboardStatusLine("Sent to PC just now", false),
            clipboardStatusLine(ClipboardSyncState(lastSource = ClipboardSource.ANDROID, lastSyncEpochMs = 5L)),
        )
    }
}
