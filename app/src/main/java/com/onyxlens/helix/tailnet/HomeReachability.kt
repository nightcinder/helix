package com.onyxlens.helix.tailnet

import android.util.Log
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.InterruptedIOException
import java.util.concurrent.CountDownLatch

/**
 * Checks that the home host accepts TCP :443 through the embedded node before routing home requests
 * through it. Simultaneous callers share one check; a failed check is kept for [recheckCooldownMs] and
 * then checked again in the background. A network change or a node restart resets it.
 */
internal class HomeReachability(
    private val homeHost: String,
    private val homePort: Int,
    private val backend: TailnetBackend,
    private val status: MutableStateFlow<TailnetStatus>,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
    private val clockMs: () -> Long,
    private val recheckCooldownMs: Long,
    private val openForward: () -> HomeForwardResolution,
    private val currentPort: () -> Int?,
) {
    private sealed interface CheckState {
        data object Unknown : CheckState
        data object Reachable : CheckState
        data class Failed(val reason: HomeRelayFailure) : CheckState
    }

    private sealed interface CheckResult {
        data object Ok : CheckResult
        data class Failed(val reason: HomeRelayFailure) : CheckResult
        data class NodeUnavailable(val reason: String) : CheckResult
    }

    private sealed interface Plan {
        data class Done(val resolution: HomeForwardResolution) : Plan
        data class Run(val flight: Flight) : Plan
        data class Wait(val flight: Flight) : Plan
    }

    private class Flight(val generation: Long) {
        val done = CountDownLatch(1)
        @Volatile var result: CheckResult = CheckResult.Ok
    }

    private val lock = Any()
    private val recheckLock = Any()
    private var state: CheckState = CheckState.Unknown
    private var generation = 0L
    private var flight: Flight? = null
    private var failedAtMs = 0L
    private var checkedPort: Int? = null
    private var dialFailuresSeen = 0L
    private var recheckJob: Job? = null

    /** Opens/reuses the home relay and returns Ready only after the home host answers the check. */
    fun awaitReady(): HomeForwardResolution {
        while (true) {
            val forward = openForward()
            if (forward !is HomeForwardResolution.Ready) return forward
            val checked = ensureAnswers(forward.localPort)
            if (checked != null) return checked
        }
    }

    /** Throws away an old check on a network change or node transition. */
    fun reset() {
        val stale = synchronized(lock) {
            generation++
            state = CheckState.Unknown
            failedAtMs = 0L
            checkedPort = null
            dialFailuresSeen = 0L
            val old = flight
            flight = null
            synchronized(recheckLock) {
                recheckJob?.cancel()
                recheckJob = null
            }
            status.update { if (it.homeFailure != null) it.copy(homeFailure = null) else it }
            old
        }
        stale?.done?.countDown()
    }

    /** Marks the check failed when Go recorded a new relay dial failure after a good check. */
    fun noteRelayFailure(): String? {
        val port = currentPort() ?: return null
        val count = dialFailureCount(backend, port)
        var publish: HomeRelayFailure? = null
        var publishGeneration = 0L
        val message = synchronized(lock) {
            val activePort = checkedPort
            val wrongPort = activePort != null && activePort != port
            if (wrongPort || count <= dialFailuresSeen || state == CheckState.Unknown) {
                null
            } else {
                val found = dialFailureReason(backend, port)
                dialFailuresSeen = count
                if (state !is CheckState.Failed) {
                    failedAtMs = clockMs()
                }
                state = CheckState.Failed(found)
                publish = found
                publishGeneration = generation
                homeUnavailableMessage(found)
            }
        }
        publish?.let { publishHomeFailure(publishGeneration, it) }
        return message
    }

    private fun ensureAnswers(port: Int, force: Boolean = false): HomeForwardResolution? {
        val failureCount = dialFailureCount(backend, port)
        return when (val plan = decide(port, failureCount, force)) {
            is Plan.Done -> plan.resolution
            is Plan.Wait -> awaitFlight(plan.flight, port)
            is Plan.Run -> runFlight(plan.flight, port)
        }
    }

    private fun decide(port: Int, failureCount: Long, force: Boolean): Plan {
        var failedNow: HomeRelayFailure? = null
        var failedGeneration = 0L
        var staleFlight: Flight? = null
        val plan = synchronized(lock) {
            if (checkedPort != port) {
                checkedPort = port
                state = CheckState.Unknown
                failedAtMs = 0L
                generation++
                dialFailuresSeen = failureCount
                staleFlight = flight
                flight = null
            }
            val now = clockMs()
            when (val current = state) {
                CheckState.Reachable -> {
                    if (failureCount <= dialFailuresSeen) {
                        Plan.Done(HomeForwardResolution.Ready(port))
                    } else {
                        val reason = dialFailureReason(backend, port)
                        dialFailuresSeen = failureCount
                        state = CheckState.Failed(reason)
                        failedAtMs = now
                        failedNow = reason
                        failedGeneration = generation
                        Plan.Done(HomeForwardResolution.Unavailable(homeUnavailableMessage(reason)))
                    }
                }
                is CheckState.Failed -> {
                    val existing = flight
                    when {
                        !force && now - failedAtMs < recheckCooldownMs ->
                            Plan.Done(HomeForwardResolution.Unavailable(homeUnavailableMessage(current.reason)))
                        existing != null -> Plan.Wait(existing)
                        else -> {
                            val next = Flight(generation)
                            flight = next
                            Plan.Run(next)
                        }
                    }
                }
                CheckState.Unknown -> {
                    val existing = flight
                    if (existing != null) {
                        Plan.Wait(existing)
                    } else {
                        val next = Flight(generation)
                        flight = next
                        Plan.Run(next)
                    }
                }
            }
        }
        staleFlight?.done?.countDown()
        failedNow?.let { publishHomeFailure(failedGeneration, it) }
        return plan
    }

    private fun runFlight(checked: Flight, port: Int): HomeForwardResolution? {
        val result = runHomeCheck()
        var applied = false
        synchronized(lock) {
            if (flight === checked && generation == checked.generation) {
                flight = null
                applied = true
                when (result) {
                    CheckResult.Ok -> {
                        state = CheckState.Reachable
                        failedAtMs = 0L
                        checkedPort = port
                        dialFailuresSeen = dialFailureCount(backend, port)
                    }
                    is CheckResult.Failed -> {
                        state = CheckState.Failed(result.reason)
                        failedAtMs = clockMs()
                    }
                    is CheckResult.NodeUnavailable -> state = CheckState.Unknown
                }
            }
            checked.result = result
        }
        checked.done.countDown()
        return when {
            !applied -> null
            result is CheckResult.Ok ->
                if (!clearHomeFailure(checked.generation)) null else HomeForwardResolution.Ready(port)
            result is CheckResult.Failed ->
                if (!publishHomeFailure(checked.generation, result.reason)) {
                    null
                } else {
                    HomeForwardResolution.Unavailable(homeUnavailableMessage(result.reason))
                }
            else -> HomeForwardResolution.Unavailable((result as CheckResult.NodeUnavailable).reason)
        }
    }

    private fun awaitFlight(checked: Flight, port: Int): HomeForwardResolution? {
        try {
            checked.done.await()
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException("Interrupted while waiting for the home server.").apply { initCause(e) }
        }
        val sameGeneration = synchronized(lock) { generation == checked.generation }
        if (!sameGeneration) return null
        return when (val result = checked.result) {
            CheckResult.Ok -> HomeForwardResolution.Ready(port)
            is CheckResult.Failed -> HomeForwardResolution.Unavailable(homeUnavailableMessage(result.reason))
            is CheckResult.NodeUnavailable -> HomeForwardResolution.Unavailable(result.reason)
        }
    }

    @Suppress("TooGenericExceptionCaught") // Gomobile maps Go errors to Exception.
    private fun runHomeCheck(): CheckResult {
        val key = try {
            backend.checkHome(homeHost, homePort)
        } catch (e: Exception) {
            Log.w(TAG, "Home relay check failed: other error (${e.javaClass.simpleName})")
            null
        }
        val reason = HomeRelayFailure.fromKey(key.orEmpty())
        return when {
            key == null -> CheckResult.Failed(HomeRelayFailure.OTHER)
            reason == null -> CheckResult.Ok
            else -> {
                val nodeState = runCatching { backend.state() }.getOrNull()
                if (nodeState == null || nodeState == "Running") {
                    CheckResult.Failed(reason)
                } else {
                    val login = if (nodeState == "NeedsLogin") {
                        runCatching { backend.loginUrl() }.getOrDefault("")
                    } else {
                        ""
                    }
                    val message = when {
                        login.isNotBlank() || nodeState == "NeedsLogin" -> TailnetNode.NEEDS_LOGIN_MESSAGE
                        nodeState == "Starting" -> TailnetNode.STARTING_TIMEOUT_MESSAGE
                        else -> status.value.error?.message ?: TailnetNode.NODE_ERROR_MESSAGE
                    }
                    CheckResult.NodeUnavailable(message)
                }
            }
        }
    }

    /**
     * Publishes a failure and schedules its recheck only while [generationAt] is still current. Returns false when
     * a reset or port change came first. The generation check and the publish share [lock], so a reset cannot slip
     * between them and leave a stale failure or recheck behind.
     */
    private fun publishHomeFailure(generationAt: Long, reason: HomeRelayFailure): Boolean {
        synchronized(lock) {
            if (generation != generationAt) return false
            Log.w(TAG, "Home relay failure: ${reason.words}")
            status.update { it.copy(homeFailure = reason) }
            synchronized(recheckLock) {
                recheckJob?.cancel()
                recheckJob = scope.launch(ioDispatcher) {
                    delay(recheckCooldownMs)
                    recheckHomeHost()
                }
            }
        }
        return true
    }

    /** Clears the published failure only while [generationAt] is still current and reachable. */
    private fun clearHomeFailure(generationAt: Long): Boolean {
        synchronized(lock) {
            if (generation != generationAt || state != CheckState.Reachable) return false
            synchronized(recheckLock) {
                recheckJob?.cancel()
                recheckJob = null
            }
            status.update { it.copy(homeFailure = null) }
        }
        return true
    }

    private fun recheckHomeHost() {
        if (homeHost.isBlank() || status.value.state != "Running") return
        var again = true
        while (again) {
            val port = currentPort() ?: (openForward() as? HomeForwardResolution.Ready)?.localPort
            again = port != null && ensureAnswers(port, force = true) == null
        }
    }

    private companion object {
        const val TAG = "HelixTailnet"

        fun dialFailureCount(backend: TailnetBackend, port: Int): Long =
            runCatching { backend.forwardDialFailureCount("tcp", port) }.getOrDefault(0L)

        fun dialFailureReason(backend: TailnetBackend, port: Int): HomeRelayFailure {
            val key = runCatching { backend.forwardDialFailure("tcp", port) }.getOrNull()
            return HomeRelayFailure.fromKey(key.orEmpty()) ?: HomeRelayFailure.OTHER
        }
    }
}
