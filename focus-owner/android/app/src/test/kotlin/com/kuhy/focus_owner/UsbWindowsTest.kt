package com.kuhy.focus_owner

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Each rule of the USB tethering windows: expiry, restart, a changed clock, an early end and a missing state. */
class UsbWindowsTest {
    private val zone = ZoneId.of("Europe/Warsaw")
    private val min = 60_000L
    private val hour = 60 * min
    private val day = 24 * hour
    private val february = LocalDate.of(2027, 2, 9)
    private val before = UsbWindows(february)

    private fun ms(text: String) = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()

    private val noon = ms("2027-02-09T12:00")
    private val start = Clocks(boot = 5, elapsedMs = 3 * hour, wallMs = noon, networkMs = noon)

    /** The same boot, [ms] later. */
    private fun Clocks.plus(ms: Long) = copy(elapsedMs = elapsedMs + ms, wallMs = wallMs + ms, networkMs = networkMs?.plus(ms))

    /** Restarted after being off for [offMs], and now on for [onMs]. */
    private fun Clocks.restarted(offMs: Long, onMs: Long) = plus(offMs + onMs).copy(boot = boot + 1, elapsedMs = onMs)

    private fun UsbWindows.begin(kind: UsbKind, now: Clocks = start) = start(kind, now, zone)!!

    @Test
    fun `nothing is allowed before a window`() = assertFalse(before.open(start))

    @Test
    fun `the test window closes by itself after 60 minutes and never opens again`() {
        val run = before.begin(UsbKind.TEST)
        assertTrue(run.open(start.plus(hour - 1)))
        assertFalse(run.open(start.plus(hour)))
        val after = run.at(start.plus(hour))
        assertNull(after.run)
        assertNull(after.start(UsbKind.TEST, start.plus(hour), zone))
    }

    @Test
    fun `the switch window closes by itself after 10 days`() {
        val run = before.begin(UsbKind.SWITCH)
        assertTrue(run.open(start.plus(10 * day - 1)))
        assertFalse(run.open(start.plus(10 * day)))
        assertNull(run.at(start.plus(10 * day)).start(UsbKind.SWITCH, start.plus(10 * day), zone))
    }

    @Test
    fun `the switch window does not start before its date, whatever the phone's clock says`() {
        val january = ms("2027-02-08T23:59")
        assertNull(before.start(UsbKind.SWITCH, start.copy(networkMs = january), zone))
        assertNull(before.start(UsbKind.SWITCH, start.copy(networkMs = null), zone))
        assertNotNull(before.start(UsbKind.SWITCH, start.copy(networkMs = january + min), zone))
    }

    @Test
    fun `only one window is open at a time`() {
        assertNull(before.begin(UsbKind.TEST).start(UsbKind.SWITCH, start.plus(min), zone))
        assertNotNull(before.begin(UsbKind.TEST).start(UsbKind.SWITCH, start.plus(hour), zone))
    }

    @Test
    fun `an early end is final`() {
        for (kind in UsbKind.entries) {
            val ended = before.begin(kind).end()!!
            assertFalse(ended.open(start.plus(min)))
            assertNull(ended.start(kind, start.plus(min), zone))
            assertNull(ended.end())
        }
    }

    @Test
    fun `the date moves only later and only before the start`() {
        val march = LocalDate.of(2027, 3, 9)
        val moved = before.moveSwitch(march)!!
        assertNull(moved.start(UsbKind.SWITCH, start, zone))
        assertNull(moved.moveSwitch(february))
        assertNull(before.moveSwitch(february))
        assertNull(before.begin(UsbKind.SWITCH).moveSwitch(march))
        assertNull(before.begin(UsbKind.SWITCH).end()!!.moveSwitch(march))
    }

    @Test
    fun `a changed clock changes nothing in the same boot`() {
        val run = before.begin(UsbKind.TEST)
        for (change in listOf(-30 * day, -hour, hour, 30 * day)) {
            for (network in listOf(true, false)) {
                fun later(ms: Long) = start.plus(ms).let {
                    it.copy(wallMs = it.wallMs + change, networkMs = it.networkMs.takeIf { network })
                }
                assertTrue(run.at(later(20 * min)).open(later(hour - 1)))
                assertFalse(run.at(later(20 * min)).open(later(hour)))
            }
        }
    }

    @Test
    fun `a restart neither ends the window nor lengthens it`() {
        val run = before.begin(UsbKind.TEST).at(start.plus(20 * min))
        assertTrue(run.open(start.plus(20 * min).restarted(10 * min, 29 * min)))
        assertFalse(run.open(start.plus(20 * min).restarted(10 * min, 30 * min)))
        assertFalse(run.open(start.plus(20 * min).restarted(40 * min, 0)))
    }

    @Test
    fun `many restarts add up`() {
        var now = start
        var state = before.begin(UsbKind.TEST)
        repeat(5) {
            now = now.restarted(2 * min, 10 * min).copy(networkMs = null)
            state = state.at(now)
        }
        assertNull(state.run)
    }

    @Test
    fun `a clock set back over a restart blocks until the time server answers`() {
        val seen = start.plus(20 * min)
        val run = before.begin(UsbKind.SWITCH).at(seen)
        val back = seen.restarted(2 * day, min).let { it.copy(wallMs = it.wallMs - 5 * day, networkMs = null) }
        assertFalse(run.open(back))
        assertEquals(run, run.at(back))
        val known = back.copy(networkMs = noon + 20 * min + 2 * day + min)
        assertTrue(run.open(known))
        assertEquals(2 * day + 21 * min, run.at(known).run!!.usedMs)
    }

    @Test
    fun `the time server corrects a wall clock that hid time over a restart`() {
        val seen = start.plus(min)
        // Off for three days, but the clock was set so that it looks like one minute.
        val lied = seen.restarted(3 * day, min).let { it.copy(wallMs = it.wallMs - 3 * day + min, networkMs = null) }
        val run = before.begin(UsbKind.SWITCH).at(seen).at(lied)
        assertEquals(3 * day + 3 * min, run.at(lied.plus(min).copy(networkMs = noon + 3 * day + 3 * min)).run!!.usedMs)
    }

    @Test
    fun `hours count only in the switch window and by its own clock`() {
        val hours = before.setHours(UsbHours(8 * 60, 14 * 60))!!
        val run = hours.begin(UsbKind.SWITCH)
        assertTrue(run.open(start.plus(2 * hour - 1)))
        assertFalse(run.open(start.plus(2 * hour)))
        assertFalse(run.open(start.plus(2 * hour).copy(wallMs = noon, networkMs = null)))
        assertTrue(run.open(start.plus(20 * hour)))
        assertEquals(2 * hour, run.nextChangeMs(start))
        assertTrue(hours.begin(UsbKind.TEST).open(start.plus(hour - 1).copy()))
        assertNull(run.setHours(null))
        val night = UsbHours(22 * 60, 6 * 60)
        assertTrue(night.holds(23 * 60) && night.holds(0) && !night.holds(6 * 60) && !night.holds(12 * 60))
    }

    @Test
    fun `it reads back what it wrote`() {
        val all = before.setHours(UsbHours(1, 2))!!.begin(UsbKind.SWITCH).at(start.plus(min))
        for (state in listOf(before, all, all.end()!!)) assertEquals(state, UsbWindows.parse(state.toJson()))
    }

    @Test
    fun `a broken state is no state`() {
        val good = before.begin(UsbKind.TEST).toJson()
        val broken = listOf(
            "", "{}", "null", good.dropLast(5), good.replace("\"usedMs\":0", "\"usedMs\":-9"),
            good.replace("\"TEST\":true", "\"TEST\":false"), good.replace("Europe/Warsaw", "Nowhere"),
        )
        for (json in broken) assertNull(json, UsbWindows.parse(json))
    }
}
