package com.kuhy.focus_owner

import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnRouteHealerTest {
    @Test
    fun `EACCES on connect is the lockdown prohibit rule`() {
        val e = ConnectException("failed to connect to /1.1.1.1 (port 443): connect failed: EACCES (Permission denied)")
        assertEquals(ProbeResult.DENIED, classifyProbeFailure(e))
    }

    @Test
    fun `denial wrapped as a cause is still a denial`() {
        val e = IOException("connect failed", RuntimeException("EACCES (Permission denied)"))
        assertEquals(ProbeResult.DENIED, classifyProbeFailure(e))
    }

    @Test
    fun `EPERM is the doze or data-saver firewall, not dead VPN routes`() {
        val e = IOException("connect failed", RuntimeException("connect failed: EPERM (Operation not permitted)"))
        assertEquals(ProbeResult.OTHER_FAILURE, classifyProbeFailure(e))
    }

    @Test
    fun `timeouts and refusals are not the routing fault`() {
        assertEquals(ProbeResult.OTHER_FAILURE, classifyProbeFailure(SocketTimeoutException("timeout")))
        assertEquals(ProbeResult.OTHER_FAILURE, classifyProbeFailure(ConnectException("ECONNREFUSED")))
        assertEquals(ProbeResult.OK, classifyProbeFailure(null))
    }

    @Test
    fun `heals only a confirmed denial with the VPN up and no recent heal`() {
        val d = ProbeResult.DENIED
        val gap = VpnRouteHealer.MIN_HEAL_GAP_MS
        assertTrue(shouldHeal(vpnConnected = true, first = d, second = d, msSinceLastHeal = gap))
        assertFalse(shouldHeal(vpnConnected = false, first = d, second = d, msSinceLastHeal = gap))
        assertFalse(shouldHeal(true, d, ProbeResult.OK, gap))
        assertFalse(shouldHeal(true, d, ProbeResult.OTHER_FAILURE, gap))
        assertFalse(shouldHeal(true, d, d, gap - 1))
    }
}
