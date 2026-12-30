package com.kuhy.focus_owner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [EnforcementDecision.blocksTethering]: the hotspot is blocked at home and
 * whenever the fence has no verdict, and allowed only when known to be away.
 */
class TetherBlockTest {

    private val policy = EnforcementFixtures.policy(true, null)
    private val installed = EnforcementFixtures.installed
    private val homeLat = EnforcementFixtures.homeLat
    private val homeLon = EnforcementFixtures.homeLon
    private val noon = 12 * 60

    /** Recent and exact. */
    private val near = fix(ageMs = 0, accuracyM = 10.0)

    private fun fix(ageMs: Long, accuracyM: Double?) =
        LocationFix(homeLat, homeLon, ageMs, accuracyM, "gps", FixOutcome.entries.first())

    private fun decide(inputs: EnforcementInputs) = EnforcementDecision.evaluate(policy, inputs)

    @Test
    fun `at home blocks the hotspot`() {
        assertTrue(decide(EnforcementInputs(installed, noon, homeLat, homeLon)).blocksTethering(near))
    }

    @Test
    fun `on home wifi blocks the hotspot even with a far-off fix`() {
        val far = EnforcementFixtures.latOffset(5000.0)
        assertTrue(decide(EnforcementInputs(installed, noon, far, homeLon, onHomeWifi = true)).blocksTethering(near))
    }

    @Test
    fun `away allows the hotspot`() {
        val far = EnforcementFixtures.latOffset(5000.0)
        assertFalse(decide(EnforcementInputs(installed, noon, far, homeLon)).blocksTethering(near))
    }

    @Test
    fun `no location fix blocks the hotspot`() {
        assertTrue(decide(EnforcementInputs(installed, noon)).blocksTethering(near))
    }

    @Test
    fun `workday lockdown away from home leaves the hotspot alone`() {
        val far = EnforcementFixtures.latOffset(5000.0)
        val decision = decide(EnforcementInputs(installed, noon, far, homeLon, lockdownActive = true))
        assertEquals(EnforcementReason.WORKDAY_LOCKDOWN, decision.reason)
        assertFalse(decision.blocksTethering(near))
    }

    @Test
    fun `workout at home still blocks the hotspot`() {
        val decision = decide(EnforcementInputs(installed, noon, homeLat, homeLon, workoutActive = true))
        assertEquals(EnforcementReason.WORKOUT, decision.reason)
        assertTrue(decision.blocksTethering(near))
    }

    @Test
    fun `a fix that could still be a home one does not prove that he is away`() {
        val out = decide(EnforcementInputs(installed, noon, EnforcementFixtures.latOffset(1000.0), homeLon))
        assertFalse(out.blocksTethering(near))
        assertTrue(out.blocksTethering(fix(ageMs = 20 * 60_000L, accuracyM = 10.0)))
        assertTrue(out.blocksTethering(fix(ageMs = 0, accuracyM = 2000.0)))
        assertTrue(out.blocksTethering(fix(ageMs = 0, accuracyM = null)))
        assertTrue(out.blocksTethering(null))
    }
}
