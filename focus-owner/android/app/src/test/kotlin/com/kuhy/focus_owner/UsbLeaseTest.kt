package com.kuhy.focus_owner

import org.junit.Assert.assertEquals
import org.junit.Test

class UsbLeaseTest {
    private val lease = UsbLease(boot = 7, untilMs = 500_000)

    @Test
    fun `it runs out by itself`() {
        assertEquals(100_000L, lease.leftMs(boot = 7, elapsedMs = 400_000))
        assertEquals(0L, lease.leftMs(boot = 7, elapsedMs = 500_000))
        assertEquals(0L, lease.leftMs(boot = 7, elapsedMs = 900_000))
    }

    @Test
    fun `a restart of the phone ends it, and no state makes it longer than its length`() {
        assertEquals(0L, lease.leftMs(boot = 8, elapsedMs = 400_000))
        assertEquals(UsbLease.LENGTH_MS, lease.leftMs(boot = 7, elapsedMs = 0))
    }
}
