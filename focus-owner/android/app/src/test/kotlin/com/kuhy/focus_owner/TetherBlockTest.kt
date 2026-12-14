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

    private fun decide(inputs: EnforcementInputs) = EnforcementDecision.evaluate(policy, inputs)

    @Test
    fun `at home blocks the hotspot`() {
        assertTrue(decide(EnforcementInputs(installed, noon, homeLat, homeLon)).blocksTethering)
    }

    @Test
    fun `on home wifi blocks the hotspot even with a far-off fix`() {
        val far = EnforcementFixtures.latOffset(5000.0)
        assertTrue(decide(EnforcementInputs(installed, noon, far, homeLon, onHomeWifi = true)).blocksTethering)
    }

    @Test
    fun `away allows the hotspot`() {
        val far = EnforcementFixtures.latOffset(5000.0)
        assertFalse(decide(EnforcementInputs(installed, noon, far, homeLon)).blocksTethering)
    }

    @Test
    fun `no location fix blocks the hotspot`() {
        assertTrue(decide(EnforcementInputs(installed, noon)).blocksTethering)
    }

    @Test
    fun `workday lockdown away from home leaves the hotspot alone`() {
        val far = EnforcementFixtures.latOffset(5000.0)
        val decision = decide(EnforcementInputs(installed, noon, far, homeLon, lockdownActive = true))
        assertEquals(EnforcementReason.WORKDAY_LOCKDOWN, decision.reason)
        assertFalse(decision.blocksTethering)
    }

    @Test
    fun `workout at home still blocks the hotspot`() {
        val decision = decide(EnforcementInputs(installed, noon, homeLat, homeLon, workoutActive = true))
        assertEquals(EnforcementReason.WORKOUT, decision.reason)
        assertTrue(decision.blocksTethering)
    }
}
