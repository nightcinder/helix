@file:OptIn(
    kotlinx.coroutines.ExperimentalCoroutinesApi::class,
    kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi::class,
)

package com.onyxlens.helix.tailnet

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A reset that lands while a failed check is publishing must win, not the stale failure. */
class HomeReachabilityPublishTest {

    private class GatedStatusFlow(initial: TailnetStatus) : MutableStateFlow<TailnetStatus> {
        private val delegate = MutableStateFlow(initial)
        @Volatile
        var beforeFailurePublish: (() -> Unit)? = null

        override var value: TailnetStatus
            get() = delegate.value
            set(value) {
                delegate.value = value
            }

        override val replayCache: List<TailnetStatus> get() = delegate.replayCache
        override val subscriptionCount: StateFlow<Int> get() = delegate.subscriptionCount

        override suspend fun collect(collector: FlowCollector<TailnetStatus>) = delegate.collect(collector)
        override fun resetReplayCache() = delegate.resetReplayCache()
        override suspend fun emit(value: TailnetStatus) = delegate.emit(value)
        override fun tryEmit(value: TailnetStatus): Boolean = delegate.tryEmit(value)

        override fun compareAndSet(expect: TailnetStatus, update: TailnetStatus): Boolean {
            if (update.homeFailure != null) beforeFailurePublish?.invoke()
            return delegate.compareAndSet(expect, update)
        }
    }

    @Test
    fun resetRacingAFinishingFailedCheck_leavesNoStaleFailure() {
        val backend = FakeTailnetBackend(reportedState = "Running").apply {
            checkBehavior = { "timed_out" }
        }
        val status = GatedStatusFlow(TailnetStatus(state = "Running"))
        val publishReached = CountDownLatch(1)
        val allowPublish = CountDownLatch(1)
        status.beforeFailurePublish = {
            publishReached.countDown()
            assertTrue("publish was not released", allowPublish.await(5, TimeUnit.SECONDS))
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val reach = HomeReachability(
                homeHost = "proxy.example.ts.net",
                homePort = 443,
                backend = backend,
                status = status,
                scope = scope,
                ioDispatcher = Dispatchers.Default,
                clockMs = { 0L },
                recheckCooldownMs = 30_000L,
                openForward = { HomeForwardResolution.Ready(41_000) },
                currentPort = { 41_000 },
            )
            val result = AtomicReference<HomeForwardResolution>()
            val worker = Thread { result.set(reach.awaitReady()) }.apply { start() }
            assertTrue(publishReached.await(5, TimeUnit.SECONDS))

            val resetter = Thread { reach.reset() }.apply { start() }
            // Old code publishes outside the lock, so the reset finishes first and the failure is written after it.
            Thread.sleep(100)
            allowPublish.countDown()
            worker.join(5_000)
            resetter.join(5_000)

            assertFalse("check worker stuck", worker.isAlive)
            assertFalse("reset stuck", resetter.isAlive)
            assertNull("the reset came after the check's generation", status.value.homeFailure)
        } finally {
            allowPublish.countDown()
            scope.cancel()
        }
    }
}
