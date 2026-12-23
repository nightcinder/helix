package com.onyxlens.helix.ui.state

import com.onyxlens.helix.core.api.WorkspaceTreeRepository
import com.onyxlens.helix.core.stream.MoonlightStreamClient
import com.onyxlens.helix.core.terminal.TerminalTransport
import com.onyxlens.helix.terminal.TerminalBufferRegistry

/**
 * Ends what a signed-in session left running: the stream, the terminal sessions and the workspace
 * (containers, file listings, the open file and the terminal tabs with their screen contents).
 */
suspend fun endSignedInSession(
    streamClient: MoonlightStreamClient,
    terminalTransport: TerminalTransport,
    workspaceRepo: WorkspaceTreeRepository,
    bufferRegistry: TerminalBufferRegistry = TerminalBufferRegistry.shared,
) {
    streamClient.disconnect()
    terminalTransport.disconnectAll()
    workspaceRepo.terminalTabs.value.forEach { bufferRegistry.remove(it.id) }
    workspaceRepo.clearWorkspace()
}
