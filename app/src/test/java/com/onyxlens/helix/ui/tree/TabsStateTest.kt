package com.onyxlens.helix.ui.tree

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Test

class TabsStateTest {

    private val files = contentTab(TabKind.FILES, hostId = 1, hostName = "core")
    private val metrics = contentTab(TabKind.METRICS, hostId = 1, hostName = "core")
    private val logs = contentTab(TabKind.LOGS, hostId = 1, hostName = "core", containerId = "abc", containerName = "web")

    @Test
    fun openAddsAndActivates() {
        val s = TabsState().open(files).open(metrics)
        assertEquals(listOf(files.id, metrics.id), s.tabs.map { it.id })
        assertEquals(metrics.id, s.activeId)
    }

    @Test
    fun reopeningSameNodeViewSelectsExistingTab() {
        val s = TabsState().open(files).open(metrics).open(files)
        assertEquals(2, s.tabs.size)
        assertEquals(files.id, s.activeId)
    }

    @Test
    fun terminalTabsAreNotDeduplicated() {
        val a = contentTab(TabKind.TERMINAL, 1, "core", terminalTabId = "t1")
        val b = contentTab(TabKind.TERMINAL, 1, "core", terminalTabId = "t2")
        assertEquals(2, TabsState().open(a).open(b).tabs.size)
    }

    @Test
    fun closingActiveTabPicksRightNeighbourThenLeft() {
        val s = TabsState().open(files).open(metrics).open(logs).select(metrics.id)
        assertEquals(logs.id, s.close(metrics.id).activeId)
        assertEquals(metrics.id, s.select(logs.id).close(logs.id).activeId)
    }

    @Test
    fun closingInactiveTabKeepsActive() {
        val s = TabsState().open(files).open(metrics).open(logs)
        val closed = s.close(files.id)
        assertEquals(logs.id, closed.activeId)
        assertEquals(2, closed.tabs.size)
    }

    @Test
    fun closingAnAsideTab_goesBackToTheTabItLayOver_notToItsNeighbour() {
        val settings = contentTab(TabKind.SETTINGS)
        val media = contentTab(TabKind.MEDIA)
        val atFiles = TabsState().open(files).open(metrics).select(files.id)
        assertEquals(files.id, atFiles.open(settings).close(settings.id).activeId)
        val oneAfterTheOther = atFiles.open(media).open(settings)
        assertEquals(files.id, oneAfterTheOther.close(settings.id).activeId)
        assertEquals(files, atFiles.open(settings).under)

        val gone = atFiles.open(settings).close(files.id)
        assertNull(gone.under)
        assertEquals(metrics.id, gone.close(settings.id).activeId)
    }

    @Test
    fun closingLastTabClearsActive() {
        val s = TabsState().open(files).close(files.id)
        assertNull(s.activeId)
        assertNull(s.active)
    }

    @Test
    fun unknownIdsAreNoOps() {
        val s = TabsState().open(files)
        assertSame(s, s.select("nope"))
        assertSame(s, s.close("nope"))
    }

    @Test
    fun streamTabsAreKeyedByHost_soTwoHostsAtOneAddressAndAddressChangesStayApart() {
        val first = contentTab(TabKind.STREAM, hostId = 1, hostName = "core", address = "192.0.2.1")
        val second = contentTab(TabKind.STREAM, hostId = 2, hostName = "desktop", address = "192.0.2.1")
        val moved = contentTab(TabKind.STREAM, hostId = 1, hostName = "core", address = "192.0.2.9")
        assertNotEquals(first.id, second.id)
        val open = TabsState().open(first).open(second).open(moved)
        assertEquals(listOf(first.id, second.id), open.tabs.map { it.id })
        assertEquals("core", open.tabs[0].title.removePrefix("Stream · "))
    }

    @Test
    fun unlistedStreamTab_isAdoptedByTheHostKeyedTabWhenTermixListsThePc() {
        val unlisted = contentTab(TabKind.STREAM, hostId = null, hostName = "192.0.2.10", address = "192.0.2.10")
        val listed = contentTab(TabKind.STREAM, hostId = 10, hostName = "core", address = "192.0.2.10")
        assertNotEquals(unlisted.id, listed.id)
        val opened = TabsState().open(files).open(unlisted)
        val adopted = opened.open(listed)
        assertEquals(listOf(files.id, listed.id), adopted.tabs.map { it.id })
        assertEquals(listed.id, adopted.activeId)
        assertEquals(10L, adopted.tabs.last().hostId)
    }

    @Test
    fun titlesNameTheSubject() {
        assertEquals("Files · core", files.title)
        assertEquals("Logs · web", logs.title)
        assertEquals("Alerts", contentTab(TabKind.ALERTS).title)
        assertEquals("alerts", contentTab(TabKind.ALERTS).id)
    }
}
