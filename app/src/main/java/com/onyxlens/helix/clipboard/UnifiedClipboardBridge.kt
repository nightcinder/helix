package com.onyxlens.helix.clipboard

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import com.onyxlens.helix.core.model.ClipboardSource
import com.onyxlens.helix.core.model.ClipboardSyncState
import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.stream.ClipboardBridge
import com.onyxlens.helix.core.terminal.TerminalTransport
import com.onyxlens.helix.stream.StreamRoutes
import com.onyxlens.helix.terminal.Vt100KeyEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

interface ClipboardAdapter {
    fun getText(): String?
    fun setText(text: String)
    fun setChangeListener(listener: ((String) -> Unit)?) {}
}

class AndroidClipboardAdapter(private val context: Context) : ClipboardAdapter {
    private val clipboard: ClipboardManager?
        get() = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager

    private var activeListener: ClipboardManager.OnPrimaryClipChangedListener? = null

    override fun getText(): String? {
        val clip = clipboard?.primaryClip ?: return null
        if (clip.itemCount > 0) {
            return clip.getItemAt(0)?.text?.toString()
        }
        return null
    }

    override fun setText(text: String) {
        val clip = ClipData.newPlainText("Helix", text)
        clipboard?.setPrimaryClip(clip)
    }

    override fun setChangeListener(listener: ((String) -> Unit)?) {
        val cm = clipboard ?: return
        activeListener?.let { cm.removePrimaryClipChangedListener(it) }
        activeListener = null
        if (listener == null) return
        val registered = ClipboardManager.OnPrimaryClipChangedListener {
            getText()?.takeIf { it.isNotEmpty() }?.let(listener)
        }
        activeListener = registered
        cm.addPrimaryClipChangedListener(registered)
    }
}

class InMemoryClipboardAdapter(private var currentText: String? = null) : ClipboardAdapter {
    private var changeListener: ((String) -> Unit)? = null

    override fun getText(): String? = currentText

    override fun setText(text: String) {
        currentText = text
        if (text.isNotEmpty()) {
            changeListener?.invoke(text)
        }
    }

    override fun setChangeListener(listener: ((String) -> Unit)?) {
        changeListener = listener
    }
}

/**
 * Unified cross-device clipboard bridge synchronizing text between Android local clipboard,
 * active Termix SSH terminal sessions (via bracketed paste), and Vibepollo over GameStream
 * mTLS (`https://<host>:47984/actions/clipboard?type=text`).
 *
 * Implements strict echo suppression by recording synced content hash before updating Android's
 * local clipboard so [ClipboardManager.OnPrimaryClipChangedListener] never re-pushes pulled text.
 */
internal class UnifiedClipboardBridge(
    private val clipboardAdapter: ClipboardAdapter,
    private val terminalTransport: TerminalTransport,
    private val activeTabProvider: () -> String?,
    private val routes: StreamRoutes,
    private val streamConfigProvider: () -> StreamConfig = { StreamConfig() },
    private val canAutoPushProvider: () -> Boolean = { true },
    private val bridgeScope: CoroutineScope? = null,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ClipboardBridge {

    companion object {
        const val BRACKETED_PASTE_START = Vt100KeyEncoder.BRACKETED_PASTE_START
        const val BRACKETED_PASTE_END = Vt100KeyEncoder.BRACKETED_PASTE_END
    }

    private val _state = MutableStateFlow(ClipboardSyncState())
    override val state: StateFlow<ClipboardSyncState> = _state.asStateFlow()

    init {
        if (bridgeScope != null) {
            clipboardAdapter.setChangeListener { text ->
                if (_state.value.autoSyncEnabled && canAutoPushProvider()) {
                    bridgeScope.launch {
                        onLocalClipboardChanged(text, ClipboardSource.ANDROID)
                    }
                }
            }
        }
    }

    override fun setAutoSync(enabled: Boolean) {
        _state.update { it.copy(autoSyncEnabled = enabled) }
    }

    override suspend fun pullFromRemote(): Result<String> = withContext(ioDispatcher) {
        _state.update { it.copy(isSyncing = true, lastError = null) }
        try {
            val config = streamConfigProvider()
            val remoteText = routes.gateway(routes.resolve(config), config.hostIp).getClipboard(config.hostIp)

            if (remoteText.isNotEmpty()) {
                val hash = remoteText.hashCode()
                // Record hash BEFORE writing Android clipboard so PrimaryClipChanged listener suppresses echo.
                _state.update {
                    it.copy(
                        lastSyncedText = remoteText,
                        lastSyncedHash = hash,
                        lastSource = ClipboardSource.HOST_REMOTE,
                        lastSyncEpochMs = System.currentTimeMillis(),
                        isSyncing = false,
                        lastError = null,
                    )
                }
                withContext(mainDispatcher) {
                    clipboardAdapter.setText(remoteText)
                }
            } else {
                _state.update { it.copy(isSyncing = false, lastError = null) }
            }
            Result.success(remoteText)
        } catch (cancelled: CancellationException) {
            _state.update { it.copy(isSyncing = false) }
            throw cancelled
        } catch (t: IOException) {
            _state.update { it.copy(isSyncing = false, lastError = t.message) }
            Result.failure(t)
        }
    }

    override suspend fun pushToRemote(text: String): Result<Unit> =
        pushInternal(text, force = false)

    override suspend fun pushLocalClipboard(): Result<Unit> {
        val localText = clipboardAdapter.getText()?.takeIf { it.isNotEmpty() }
            ?: _state.value.lastSyncedText.orEmpty()
        if (localText.isEmpty()) {
            _state.update { it.copy(lastError = "Local clipboard is empty") }
            return Result.failure(IllegalStateException("Local clipboard is empty"))
        }
        return pushInternal(localText, force = true)
    }

    private suspend fun pushInternal(text: String, force: Boolean): Result<Unit> = withContext(ioDispatcher) {
        if (text.isEmpty()) return@withContext Result.success(Unit)

        if (!force && text == _state.value.lastSyncedText && text.hashCode() == _state.value.lastSyncedHash) {
            return@withContext Result.success(Unit)
        }

        _state.update { it.copy(isSyncing = true, lastError = null) }
        try {
            val config = streamConfigProvider()
            routes.gateway(routes.resolve(config), config.hostIp).setClipboard(config.hostIp, text)

            val hash = text.hashCode()
            _state.update {
                it.copy(
                    lastSyncedText = text,
                    lastSyncedHash = hash,
                    lastSource = ClipboardSource.ANDROID,
                    lastSyncEpochMs = System.currentTimeMillis(),
                    isSyncing = false,
                    lastError = null,
                )
            }
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            _state.update { it.copy(isSyncing = false) }
            throw cancelled
        } catch (t: IOException) {
            _state.update { it.copy(isSyncing = false, lastError = t.message) }
            Result.failure(t)
        }
    }

    override suspend fun pasteToActiveTerminal(text: String): Result<Unit> {
        val activeTabId = activeTabProvider()
            ?: return Result.failure(IllegalStateException("No active terminal tab selected"))

        return try {
            val bracketedPayload = "$BRACKETED_PASTE_START$text$BRACKETED_PASTE_END"
            terminalTransport.sendInput(activeTabId, bracketedPayload)

            val hash = text.hashCode()
            _state.update {
                it.copy(
                    lastSyncedText = text,
                    lastSyncedHash = hash,
                    lastSource = ClipboardSource.SSH_TERMINAL,
                    lastSyncEpochMs = System.currentTimeMillis(),
                )
            }
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    override suspend fun onLocalClipboardChanged(
        text: String,
        source: ClipboardSource,
    ): Result<Unit> {
        val hash = text.hashCode()

        // Echo suppression: Ignore if identical to last synced text
        if (text == _state.value.lastSyncedText && hash == _state.value.lastSyncedHash) {
            return Result.success(Unit)
        }

        return if (_state.value.autoSyncEnabled && source != ClipboardSource.HOST_REMOTE) {
            pushInternal(text, force = false)
        } else {
            _state.update {
                it.copy(
                    lastSyncedText = text,
                    lastSyncedHash = hash,
                    lastSource = source,
                    lastSyncEpochMs = System.currentTimeMillis(),
                )
            }
            Result.success(Unit)
        }
    }


}
