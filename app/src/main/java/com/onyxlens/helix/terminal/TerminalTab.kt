package com.onyxlens.helix.terminal

import com.onyxlens.helix.core.model.AuthError
import com.onyxlens.helix.core.model.TerminalConnectionState
import com.onyxlens.helix.core.model.TerminalProblem
import com.onyxlens.helix.core.model.TerminalSessionConfig
import com.onyxlens.helix.core.model.TerminalSize
import com.onyxlens.helix.core.terminal.TerminalEvent.StateChanged
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Helix signs in by itself, but not again and again. */
private fun TerminalAccess.maySignIn(lastAtMs: Long?): Boolean =
    canSignIn && (lastAtMs == null || nowMs() - lastAtMs >= TermixWebSocketTerminalTransport.REAUTH_MIN_INTERVAL_MS)

/**
 * One tab and the connection it has now. Whatever ends a connection comes to [ended], and only [Ending] says what
 * follows. A tab that rests has no socket, no timer and no job, so nothing that happens later can wake it.
 */
internal class TerminalTab(private val id: String, private val access: TerminalAccess) {
    private enum class Doing { RESTING, WAITING, SIGNING_IN, OPENING, RUNNING }

    private val voice = TerminalVoice(id, access.queue)
    private var config: TerminalSessionConfig? = null
    private var doing = Doing.RESTING
    private var end: TerminalEnd? = null
    private var later: Job? = null

    /** Goes up with everything that makes earlier plans void. */
    private var turn = 0
    private var tries = 0
    private var hadShell = false
    private var signInAsked = false
    private var lastSignInAtMs: Long? = null

    @Volatile
    var line: TerminalConnection? = null
        private set

    /** Kept without a connection too: the next one starts with it. */
    @Volatile
    var size: TerminalSize = TerminalSize()

    val shown: StateChanged? get() = voice.shown

    fun connect(wanted: TerminalSessionConfig): Job = synchronized(this) {
        config = wanted
        size = wanted.size
        tries = 0
        signInAsked = false
        letGo("Reconnecting")
        voice.startAfresh()
        voice.show(StateChanged(id, TerminalConnectionState.Connecting))
        open(wanted)
    }

    /** The user wants it now. A try that Helix makes by itself gives way, one that the user started goes on. */
    fun reconnect(): Job? = synchronized(this) {
        val busy = when (doing) {
            Doing.RUNNING, Doing.SIGNING_IN -> true
            Doing.OPENING -> shown?.state == TerminalConnectionState.Connecting
            Doing.RESTING, Doing.WAITING -> false
        }
        config?.takeIf { !busy }?.let { connect(it.copy(size = size)) }
    }

    /**
     * The user signs in, or another screen already unlocked the key ([alreadyUnlocked]). Only for a tab that rests
     * because its key is locked.
     */
    fun signInAgain(alreadyUnlocked: Boolean = false) = synchronized(this) {
        val locked = end?.takeIf { doing == Doing.RESTING && it.ending.state == TerminalConnectionState.DataExpired }
        if (locked != null) {
            signInAsked = true
            if (alreadyUnlocked) {
                config?.let { connect(it.copy(size = size)) }
            } else {
                letGo("Signing in")
                signIn(locked)
            }
        }
    }

    /** The sockets of the old network are dead. A sign-in goes on, and a tab that has ended stays ended. */
    fun networkChanged() = synchronized(this) {
        val wanted = config
        val comesBack = when (doing) {
            Doing.OPENING, Doing.RUNNING, Doing.WAITING -> true
            Doing.SIGNING_IN -> false
            Doing.RESTING -> end?.ending?.next == NextStep.TRY_AGAIN
        }
        if (comesBack && wanted != null) {
            letGo("Network changed", abort = true)
            tries = 0
            val lost = TerminalEnd(Ending.LOST, "The network changed").knowing(hadShell, signInAsked)
            voice.show(StateChanged(id, TerminalConnectionState.Reconnecting, null, lost.message, lost.ending.problem))
            open(wanted)
        }
    }

    /** The user closed the tab or signed out. */
    fun close() = synchronized(this) {
        letGo("Client disconnected")
        config = null
        end = null
        doing = Doing.RESTING
        voice.startAfresh()
        voice.show(StateChanged(id, TerminalConnectionState.Disconnected))
        voice.forget()
    }

    private fun letGo(reason: String, abort: Boolean = false) {
        turn++
        later?.cancel()
        line?.hangUp(reason, abort)
        line = null
    }

    private fun open(wanted: TerminalSessionConfig): Job {
        doing = Doing.OPENING
        val next = TerminalConnection({ wanted.copy(size = size) }, access, lock = this, tab = LineOwner())
        line = next
        return next.dial()
    }

    /** The one place where a connection that is over turns into what the tab shows and does next. */
    private fun ended(how: TerminalEnd) {
        if (line?.ranWell() == true) tries = 0
        letGo("Over")
        end = how
        val again = how.ending.next == NextStep.TRY_AGAIN
        // While Helix tries again by itself, the reason is in the tab already.
        how.saidBy?.let { voice.words(how.message.orEmpty(), by = it, inTab = !again || tries == 0) }
        when {
            again -> tryAgain(how)
            how.ending.next == NextStep.SIGN_IN && access.maySignIn(lastSignInAtMs) -> signIn(how)
            else -> rest(how)
        }
    }

    /** 1 s, 2 s, 4 s and so on, up to the last try. */
    private fun tryAgain(how: TerminalEnd) {
        val problem = how.ending.problem
        voice.show(StateChanged(id, TerminalConnectionState.Disconnected, null, how.message, problem))
        tries++
        if (tries > TermixWebSocketTerminalTransport.MAX_RECONNECT_ATTEMPTS) {
            val attempts = TermixWebSocketTerminalTransport.MAX_RECONNECT_ATTEMPTS
            // The last thing in the tab, so it says why as well.
            val gaveUp = "Reconnect failed after $attempts attempts. ${how.message.orEmpty()}"
            voice.words(gaveUp, BY_HELIX)
            rest(how.copy(message = gaveUp))
            return
        }
        doing = Doing.WAITING
        voice.show(StateChanged(id, TerminalConnectionState.Reconnecting, null, how.message, problem, tries))
        val mine = turn
        val pause = TermixWebSocketTerminalTransport.backoffDelayMs(tries)
        later = access.scope.launch {
            delay(pause)
            synchronized(this@TerminalTab) { config?.takeIf { turn == mine }?.let(::open) }
        }
    }

    private fun signIn(locked: TerminalEnd) {
        doing = Doing.SIGNING_IN
        lastSignInAtMs = access.nowMs()
        val signingIn = TerminalProblem.SIGNING_IN
        voice.show(StateChanged(id, TerminalConnectionState.Reconnecting, problem = signingIn))
        val mine = turn
        later = access.scope.launch {
            val unlocked = access.signIn()
            synchronized(this@TerminalTab) {
                val wanted = config?.takeIf { turn == mine }
                when {
                    wanted == null -> Unit
                    unlocked -> {
                        voice.show(StateChanged(id, TerminalConnectionState.Connecting))
                        open(wanted)
                    }
                    else -> rest(locked.knowing(hadShell, signInAsked))
                }
            }
        }
    }

    /** Only the user goes on from here, or the network when the connection was lost. */
    private fun rest(how: TerminalEnd) {
        doing = Doing.RESTING
        end = how
        tries = 0
        signInAsked = false
        if (how.ending.state == TerminalConnectionState.DataExpired) {
            voice.locked(how.message ?: AuthError.CODE_DATA_EXPIRED)
        }
        voice.show(StateChanged(id, how.ending.state, null, how.message, how.ending.problem))
    }

    private inner class LineOwner : TerminalConnection.Owner {
        override fun onShell(sessionId: String?) {
            doing = Doing.RUNNING
            hadShell = true
            signInAsked = false
            voice.show(StateChanged(id, TerminalConnectionState.Connected, sessionId))
        }

        override fun onOutput(data: String) = voice.output(data)

        override fun onComplaint(words: String) = voice.words(words, BY_TERMIX)

        override fun onEnd(end: TerminalEnd) = ended(end.knowing(hadShell, signInAsked))
    }
}
