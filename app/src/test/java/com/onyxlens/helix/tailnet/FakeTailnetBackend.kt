package com.onyxlens.helix.tailnet

import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** A backend with the same shape as the gomobile bridge, for lifecycle and routing tests. */
internal class FakeTailnetBackend(
    @Volatile var reportedState: String = "Running",
    @Volatile var reportedLoginUrl: String = "",
    @Volatile var failStart: Boolean = false,
) : TailnetBackend {
    val starts = AtomicInteger(0)
    val stops = AtomicInteger(0)
    val networkNotifications = AtomicInteger(0)
    val openedForwards = CopyOnWriteArrayList<Triple<String, String, Int>>()
    val stoppedForwards = CopyOnWriteArrayList<Pair<String, Int>>()
    val checkCalls = AtomicInteger(0)
    val checkedHosts = CopyOnWriteArrayList<Pair<String, Int>>()
    private val nextPort = AtomicInteger(45_000)
    private val dialFailures = ConcurrentHashMap<Pair<String, Int>, Pair<String, Long>>()

    /** Called with the 1-based check number; returns "" when the home host answers. */
    @Volatile
    var checkBehavior: (Int) -> String = { "" }

    fun recordDialFailure(protocol: String, port: Int, reason: String) {
        dialFailures.compute(protocol to port) { _, old ->
            reason to ((old?.second ?: 0L) + 1L)
        }
    }

    override fun start(stateDir: String, hostname: String) {
        starts.incrementAndGet()
        if (failStart) throw IOException("node start boom")
    }

    override fun state(): String = reportedState

    override fun loginUrl(): String = reportedLoginUrl

    override fun forward(protocol: String, localPort: Int, remoteHost: String, remotePort: Int): Int {
        val assigned = if (localPort == 0) nextPort.incrementAndGet() else localPort
        openedForwards += Triple(protocol, remoteHost, remotePort)
        return assigned
    }

    override fun stopForward(protocol: String, port: Int) {
        stoppedForwards += protocol to port
        dialFailures.remove(protocol to port)
    }

    override fun notifyNetworkChange() {
        networkNotifications.incrementAndGet()
    }

    override fun stop() {
        stops.incrementAndGet()
    }

    override fun checkHome(remoteHost: String, remotePort: Int): String {
        val call = checkCalls.incrementAndGet()
        checkedHosts += remoteHost to remotePort
        return checkBehavior(call)
    }

    override fun forwardDialFailure(protocol: String, port: Int): String =
        dialFailures[protocol to port]?.first.orEmpty()

    override fun forwardDialFailureCount(protocol: String, port: Int): Long =
        dialFailures[protocol to port]?.second ?: 0L
}
