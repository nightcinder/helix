package com.onyxlens.helix.ui.terminal

import com.onyxlens.helix.core.model.TerminalConnectionState
import com.onyxlens.helix.core.model.TerminalProblem
import com.onyxlens.helix.core.model.TerminalTabState
import com.onyxlens.helix.core.model.TerminalTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalNoticeTest {
    private fun tab(
        state: TerminalConnectionState,
        problem: TerminalProblem? = null,
        message: String? = null,
        attempt: Int = 0,
    ) = TerminalTabState(
        id = "t",
        title = "core",
        target = TerminalTarget.SshHost(hostId = 1L, hostName = "core"),
        state = state,
        errorMessage = message,
        problem = problem,
        attempt = attempt,
    )

    private fun notice(tab: TerminalTabState, slow: Boolean = false, unsent: Boolean = false) =
        terminalNotice(tab, slow, unsent)

    @Test
    fun aRunningShellSaysNothing() =
        assertNull(notice(tab(TerminalConnectionState.Connected), slow = true, unsent = true))

    @Test
    fun connecting_saysSo_andOnlyLaterThatNobodyAnswers() {
        val connecting = tab(TerminalConnectionState.Connecting)
        assertEquals(TerminalNotice("Connecting to core"), notice(connecting))
        assertEquals("No answer yet. Helix waits up to 130 seconds for one.", notice(connecting, slow = true)?.detail)

        val console = TerminalTarget.DockerConsole(hostId = 1L, hostName = "core", containerId = "c1")
        val slowConsole = notice(connecting.copy(target = console), slow = true)
        assertEquals("No answer yet. Helix waits up to 90 seconds for one.", slowConsole?.detail)
    }

    @Test
    fun aShellThatIsOver_saysWhatIsKnownAboutIt() {
        fun detail(problem: TerminalProblem, message: String?) =
            notice(tab(TerminalConnectionState.Disconnected, problem, message))?.detail
        assertNull(detail(TerminalProblem.ENDED, null))
        assertEquals("Exit code 1.", detail(TerminalProblem.ENDED, "Exit code 1"))
        assertEquals(
            "It was stopped, or the host closed the connection.",
            detail(TerminalProblem.SHELL_GONE, "Connection lost"),
        )
        assertEquals(
            "Another client took it over. Reconnect opens a new one here.",
            detail(TerminalProblem.TAKEN_OVER, "Session was attached from another tab"),
        )
    }

    @Test
    fun aLostConnection_countsTheTries_andSaysThatTheTextIsStillThere() {
        val lost = tab(TerminalConnectionState.Reconnecting, TerminalProblem.LOST, "Network is unreachable", 2)
        assertEquals(
            TerminalNotice(
                title = "Lost the connection to core",
                detail = "Network is unreachable. Trying again, 2 of 6. What you wrote is still here.",
                action = TerminalAction.RECONNECT,
            ),
            notice(lost, unsent = true),
        )
    }

    @Test
    fun aRefusal_showsTheWordsOfTermixOnce() {
        val refused = tab(TerminalConnectionState.Error, TerminalProblem.REFUSED, "Permission denied (publickey).")
        assertEquals("No shell on core", notice(refused)?.title)
        assertEquals("Permission denied (publickey).", notice(refused)?.detail)
    }

    @Test
    fun everyProblemHasItsOwnTitle_andOneThingToDo() {
        val stopped = TerminalProblem.entries - TerminalProblem.SIGNING_IN - TerminalProblem.SIGN_IN_FAILED
        val notices = stopped.map { notice(tab(TerminalConnectionState.Error, it)) }
        assertEquals(stopped.size, notices.map { it?.title }.distinct().size)
        notices.forEach {
            assertEquals(TerminalAction.RECONNECT, it?.action)
            assertFalse(it?.locked == true)
        }
    }

    @Test
    fun whatHelixCannotType_saysWhereToFixIt() {
        listOf(
            TerminalProblem.PASSWORD_WANTED,
            TerminalProblem.PASSPHRASE_WANTED,
            TerminalProblem.CODE_WANTED,
            TerminalProblem.LOGIN_METHOD_REFUSED,
            TerminalProblem.TERMIX_STEP_WANTED,
        ).forEach { problem ->
            val detail = notice(tab(TerminalConnectionState.Error, problem))?.detail
            assertTrue("$problem: $detail", detail?.contains("Termix") == true)
        }
    }

    @Test
    fun aLockedKey_hasOneWayOut_beforeDuringAndAfterASignInThatFailed() {
        val locked = notice(tab(TerminalConnectionState.DataExpired))
        val signingIn = notice(tab(TerminalConnectionState.Reconnecting, TerminalProblem.SIGNING_IN))
        val failed = notice(tab(TerminalConnectionState.DataExpired, TerminalProblem.SIGN_IN_FAILED))
        listOf(locked, signingIn, failed).forEach {
            assertNotNull(it)
            assertTrue(it?.locked == true)
            assertEquals(TerminalAction.SIGN_IN, it?.action)
        }
        assertEquals(listOf(false, true, false), listOf(locked, signingIn, failed).map { it?.busy })
        assertEquals("The sign-in did not unlock it. Try it again.", failed?.detail)
    }

    @Test
    fun consoleTabsGoByTheContainer_untilTwoWouldLookTheSame() {
        fun console(id: String, host: String, container: String): TerminalTabState {
            val target = TerminalTarget.DockerConsole(
                hostId = 1L,
                hostName = host,
                containerId = id,
                containerName = container,
            )
            return TerminalTabState(id = id, title = target.defaultTitle, target = target)
        }
        val web = console("a", "core", "web")
        val db = console("b", "core", "db")
        val otherDb = console("c", "nas", "db")

        assertEquals("web", terminalTabLabels(listOf(web, db)).getValue("a"))
        val labels = terminalTabLabels(listOf(web, db, otherDb))
        assertEquals("web", labels.getValue("a"))
        assertEquals(3, labels.values.distinct().size)
    }
}
