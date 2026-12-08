package com.kuhy.focus_owner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fast arrival at home: the home-Wi-Fi input to the decision, when a fix may
 * teach [HomeWifi], and [HomeWatchLogic]'s cadence and trigger.
 */
class HomeArrivalTest {

    private val installed = EnforcementFixtures.installed
    private val homeLon = EnforcementFixtures.homeLon
    private fun latOffset(m: Double) = EnforcementFixtures.latOffset(m)
    private fun policy() = EnforcementFixtures.policy()
    private val noon = 12 * 60

    // --- decision -----------------------------------------------------------

    @Test
    fun `home wifi overrides a fix that reads outside the fence`() {
        // The 2026-12-08 case: indoors, the newest fix is 225 m out.
        val decision = EnforcementDecision.evaluate(
            policy(),
            EnforcementInputs(installed, noon, latOffset(225.0), homeLon, onHomeWifi = true),
        )
        assertEquals(EnforcementReason.AT_HOME, decision.reason)
        assertEquals(true, decision.insideFence)
        // The measured distance is still reported, so the log stays honest.
        assertEquals(225.0, decision.distanceM!!, 1.0)
    }

    @Test
    fun `home wifi with no fix is AT_HOME rather than LOCATION_UNKNOWN`() {
        val decision = EnforcementDecision.evaluate(
            policy(),
            EnforcementInputs(installed, noon, onHomeWifi = true),
        )
        assertEquals(EnforcementReason.AT_HOME, decision.reason)
        assertEquals(true, decision.insideFence)
        assertNull(decision.distanceM)
    }

    @Test
    fun `being off home wifi never makes the phone away`() {
        val decision = EnforcementDecision.evaluate(
            policy(),
            EnforcementInputs(installed, noon, latOffset(20.0), homeLon, onHomeWifi = false),
        )
        assertEquals(EnforcementReason.AT_HOME, decision.reason)
    }

    @Test
    fun `away without home wifi is unchanged`() {
        val decision = EnforcementDecision.evaluate(
            policy(),
            EnforcementInputs(installed, noon, latOffset(5000.0), homeLon),
        )
        assertEquals(EnforcementReason.AWAY, decision.reason)
    }

    @Test
    fun `home wifi does not loosen the curfew`() {
        val decision = EnforcementDecision.evaluate(
            policy(),
            EnforcementInputs(installed, 23 * 60 + 30, latOffset(5000.0), homeLon, onHomeWifi = true),
        )
        assertEquals(EnforcementReason.CURFEW, decision.reason)
    }

    // --- learning -----------------------------------------------------------

    private fun fix(ageMs: Long = 10_000, accuracyM: Double? = 10.0) =
        LocationFix(1.0, 2.0, ageMs, accuracyM, "gps", FixOutcome.ACTIVE_OK)

    @Test
    fun `a precise recent fix well inside teaches the home network`() {
        assertTrue(HomeWifi.shouldLearn(fix(), distanceM = 20.0, radiusM = 150.0))
    }

    @Test
    fun `a typical indoor fix at home still teaches`() {
        // 2026-12-08: 3 m from home at ±100 m, fix 7 s old.
        assertTrue(HomeWifi.shouldLearn(fix(accuracyM = 100.0), 3.0, 150.0))
    }

    @Test
    fun `an error circle reaching past the fence does not teach`() {
        // 120 m out at ±40 m could be next door's router.
        assertFalse(HomeWifi.shouldLearn(fix(accuracyM = 40.0), 120.0, 150.0))
    }

    @Test
    fun `a vague, stale or unknown fix does not teach`() {
        assertFalse(HomeWifi.shouldLearn(fix(accuracyM = 120.0), 10.0, 150.0))
        assertFalse(HomeWifi.shouldLearn(fix(ageMs = 5L * 60 * 1000), 10.0, 150.0))
        assertFalse(HomeWifi.shouldLearn(fix(accuracyM = null), 10.0, 150.0))
        assertFalse(HomeWifi.shouldLearn(null, 10.0, 150.0))
        assertFalse(HomeWifi.shouldLearn(fix(), null, 150.0))
    }

    @Test
    fun `redacted and empty BSSIDs are not identities`() {
        assertNull(HomeWifi.normalise("02:00:00:00:00:00"))
        assertNull(HomeWifi.normalise(""))
        assertNull(HomeWifi.normalise(null))
        assertEquals("aa:bb:cc:dd:ee:ff", HomeWifi.normalise(" AA:BB:CC:DD:EE:FF "))
    }

    // --- watcher ------------------------------------------------------------

    @Test
    fun `cadence is 5 s near the fence and relaxes with distance`() {
        assertEquals(5_000L, HomeWatchLogic.intervalMs(200.0, 10.0, 150.0))
        assertEquals(5_000L, HomeWatchLogic.intervalMs(100.0, 10.0, 150.0))
        assertEquals(15_000L, HomeWatchLogic.intervalMs(150.0 + 700.0, 0.0, 150.0))
        assertEquals(300_000L, HomeWatchLogic.intervalMs(50_000.0, 20.0, 150.0))
    }

    @Test
    fun `a far fix cannot be outrun to the fence edge`() {
        // At the approach speed the phone must still be outside at the next fix.
        for (d in listOf(400.0, 1_000.0, 3_000.0, 9_000.0, 20_000.0)) {
            val interval = HomeWatchLogic.intervalMs(d, 0.0, 150.0)
            val travelled = HomeWatchLogic.APPROACH_SPEED_M_PER_S * interval / 1000.0
            assertTrue("$d m: $interval ms", interval == 5_000L || travelled <= d - 150.0)
        }
    }

    @Test
    fun `a vague fix is treated as possibly closer`() {
        assertEquals(5_000L, HomeWatchLogic.intervalMs(1_000.0, 900.0, 150.0))
    }

    @Test
    fun `no fix yet watches at the fastest cadence`() {
        assertEquals(5_000L, HomeWatchLogic.intervalMs(null, null, 150.0))
    }

    @Test
    fun `arrival triggers once, only when the last pass was outside`() {
        assertTrue(HomeWatchLogic.shouldTrigger(true, lastPassInside = false, nowMs = 100_000, lastTriggerMs = 0))
        assertFalse(HomeWatchLogic.shouldTrigger(true, lastPassInside = true, nowMs = 100_000, lastTriggerMs = 0))
        assertFalse(HomeWatchLogic.shouldTrigger(false, lastPassInside = false, nowMs = 100_000, lastTriggerMs = 0))
        // Debounced: a pass that disagreed is not re-run on every 5 s fix.
        assertFalse(HomeWatchLogic.shouldTrigger(true, false, nowMs = 100_000, lastTriggerMs = 95_000))
    }
}
