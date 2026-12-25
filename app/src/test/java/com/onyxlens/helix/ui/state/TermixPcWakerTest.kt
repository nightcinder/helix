package com.onyxlens.helix.ui.state

import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.MonitoringSnapshot
import com.onyxlens.helix.core.model.TermixApiException
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.model.WolWakeResult
import com.onyxlens.helix.core.stream.WakeFailure
import com.onyxlens.helix.core.stream.WakeRefusal
import com.onyxlens.helix.monitoring.HostKeyMatcher
import com.onyxlens.helix.ui.FakeAuthManager
import com.onyxlens.helix.ui.FakeHomelabRepository
import com.onyxlens.helix.ui.FakeMonitoringRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What Termix says to a wake, and what it knows about the PC afterwards. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TermixPcWakerTest {

    private val repository = FakeHomelabRepository()
    private val auth = FakeAuthManager()
    private val waker = TermixPcWaker(auth, repository, monitoringRepository = null)
    private val desk = TermixHost(id = 3, name = "desk", ip = "192.0.2.20", macAddress = "02:00:00:00:00:20")

    @Test
    fun aSentWake_isNoRefusal() = runTest {
        assertNull(waker.wake(desk))
        assertEquals(Triple("02:00:00:00:00:20", "desk", 3L), repository.wakeDeviceCalledWith)
    }

    @Test
    fun everyRefusalSaysWhy() = runTest {
        suspend fun answer(result: Result<WolWakeResult>): WakeRefusal? {
            repository.wakeAnswer = result
            return waker.wake(desk)
        }
        assertEquals(
            WakeRefusal(WakeFailure.REFUSED, "Device is disabled"),
            answer(Result.success(WolWakeResult(success = false, message = "Device is disabled"))),
        )
        assertEquals(WakeRefusal(WakeFailure.REFUSED), answer(Result.success(WolWakeResult(success = false))))
        assertEquals(
            WakeRefusal(WakeFailure.NO_DEVICE),
            answer(Result.failure(TermixApiException.HttpError(httpStatus = 404))),
        )
        assertEquals(
            WakeRefusal(WakeFailure.REFUSED, "not allowed"),
            answer(Result.failure(TermixApiException.HttpError(httpStatus = 403, message = "not allowed"))),
        )
        assertEquals(
            WakeRefusal(WakeFailure.REFUSED, "Sign in to Termix again, then try again."),
            answer(Result.failure(TermixApiException.Unauthorized())),
        )
        assertEquals(
            "it did answer",
            WakeRefusal(WakeFailure.UNREADABLE),
            answer(Result.failure(TermixApiException.ParseError("unexpected token"))),
        )
        assertEquals(
            WakeRefusal(WakeFailure.NOT_SENT, "Termix did not answer"),
            answer(Result.failure(TermixApiException.NetworkError("Termix did not answer"))),
        )
    }

    @Test
    fun whetherThePcIsUp_isOnlySaidWhenTermixAnswers() = runTest {
        repository._hosts.value = listOf(desk.copy(status = HostStatus.SLEEPING))
        assertEquals(false, waker.isUp(desk))
        repository._hosts.value = listOf(desk.copy(status = HostStatus.ONLINE))
        assertEquals(true, waker.isUp(desk))
        repository.dashboardError = TermixApiException.NetworkError("timeout")
        assertNull("an old answer is not an answer", waker.isUp(desk))
    }

    /** Termix says nothing about this PC. The monitoring found it down before the wake and has to look again. */
    @Test
    fun aPcThatOnlyTheMonitoringKnows_isLookedAtAgain() = runTest {
        val key = HostKeyMatcher.canonicalKeyForHost(desk)
        val monitoring = FakeMonitoringRepository()
        monitoring._snapshot.value = MonitoringSnapshot(hostUpByKey = mapOf(key to false))
        monitoring.onRefresh = { MonitoringSnapshot(hostUpByKey = mapOf(key to true)) }
        repository._hosts.value = listOf(desk.copy(status = HostStatus.UNKNOWN))
        assertEquals(true, TermixPcWaker(auth, repository, monitoring).isUp(desk))
    }

    @Test
    fun signingOut_isPassedOn() = runTest {
        auth.signInWithPasskey(null)
        assertEquals(true, waker.signedIn.first())
        auth.signOut()
        assertEquals(false, waker.signedIn.first())
    }
}
