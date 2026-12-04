package com.kuhy.focus_owner

import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnRouteHealerTest {
    private val dead = VpnFault.DEAD_ROUTES
    private val hung = VpnFault.HUNG_TUNNEL
    private val none = VpnFault.NONE
    private val longAgo = Long.MAX_VALUE / 2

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
    fun `a denied route probe is dead routes whatever else holds`() {
        val s = VpnSample(ProbeResult.DENIED, endToEnd = null, underlyingValidated = false)
        assertEquals(dead, diagnose(s, endToEndProven = false))
    }

    @Test
    fun `hung tunnel needs a failed fetch, a validated network and a proven probe`() {
        val hungSample = VpnSample(ProbeResult.OTHER_FAILURE, endToEnd = false, underlyingValidated = true)
        assertEquals(hung, diagnose(hungSample, endToEndProven = true))
        // Never worked through this VPN: its own rules may block us. Leave it.
        assertEquals(none, diagnose(hungSample, endToEndProven = false))
        // No internet anywhere is not the VPN's fault.
        assertEquals(none, diagnose(hungSample.copy(underlyingValidated = false), true))
        // Not measured (screen off, doze, blocked): no verdict.
        assertEquals(none, diagnose(hungSample.copy(endToEnd = null), true))
        assertEquals(none, diagnose(hungSample.copy(endToEnd = true), true))
    }

    @Test
    fun `heals only a fault seen twice, outside the gap`() {
        assertTrue(shouldHeal(dead, dead, longAgo, failedStreak = 0))
        assertTrue(shouldHeal(hung, dead, longAgo, 0))
        assertFalse(shouldHeal(dead, none, longAgo, 0))
        assertFalse(shouldHeal(none, dead, longAgo, 0))
        assertFalse(shouldHeal(dead, dead, healGapMs(0) - 1, 0))
        assertTrue(shouldHeal(dead, dead, healGapMs(0), 0))
    }

    @Test
    fun `heals that do not fix it back off`() {
        assertEquals(listOf(2L, 10L, 30L, 120L, 120L, 120L).map { it * 60_000 }, (0..5).map(::healGapMs))
        assertFalse(shouldHeal(dead, dead, 5 * 60_000, failedStreak = 1))
        assertTrue(shouldHeal(dead, dead, 10 * 60_000, failedStreak = 1))
    }

    @Test
    fun `dead routes retry forever, a hung tunnel gives up until it clears`() {
        assertTrue(shouldHeal(dead, dead, longAgo, failedStreak = 50))
        assertTrue(shouldHeal(hung, hung, longAgo, MAX_HUNG_HEALS - 1))
        assertFalse(shouldHeal(hung, hung, longAgo, MAX_HUNG_HEALS))
        // Dead routes seen in either sample are a definite fault: still healed.
        assertTrue(shouldHeal(hung, dead, longAgo, MAX_HUNG_HEALS))
    }
}
