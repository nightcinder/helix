package com.onyxlens.helix.ui.stream

import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.SiteConfig
import com.onyxlens.helix.core.model.TermixHost
import org.junit.After
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

class MoonlightHostsTest {
    private val originalName = SiteConfig.streamHostName

    @After
    fun restore() {
        SiteConfig.streamHostName = originalName
    }

    @Test
    fun onlyRealMoonlightHostsAreListed() {
        SiteConfig.streamHostName = "desktop"
        val hosts = listOf(
            TermixHost(id = 1, name = "alpha", ip = "192.0.2.1", os = "linux", status = HostStatus.ONLINE),
            TermixHost(id = 2, name = "bravo", ip = "192.0.2.2", os = "linux", status = HostStatus.ONLINE),
            TermixHost(id = 3, name = "charlie", ip = "192.0.2.3", os = "linux", status = HostStatus.ONLINE),
            TermixHost(id = 4, name = "lab-ipmi", ip = "192.0.2.4", status = HostStatus.ONLINE),
            TermixHost(id = 5, name = "alpha (root tools)", ip = "192.0.2.5", os = "linux", status = HostStatus.ONLINE),
            TermixHost(id = 6, name = "edge-pc", ip = "192.0.2.6", os = "linux", status = HostStatus.ONLINE),
            TermixHost(id = 7, name = "desktop", ip = "192.0.2.7", os = "linux", status = HostStatus.OFFLINE),
            TermixHost(id = 8, name = "winbox", ip = "192.0.2.8", os = "Windows 11", status = HostStatus.ONLINE),
        )
        val listed = moonlightHosts(hosts)
        assertEquals(listOf("desktop", "winbox"), listed.map { it.name })
        // An offline configured host stays listed as offline; it is never replaced by another Termix host.
        assertEquals(HostStatus.OFFLINE, listed.first().status)
        assertTrue(
            listed.none {
                it.name in setOf("alpha", "bravo", "charlie", "lab-ipmi", "alpha (root tools)", "edge-pc")
            },
        )
    }
}
