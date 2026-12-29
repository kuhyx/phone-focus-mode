// A second user, a private space or a moved clock are ways around a pass.

package com.kuhy.focus_owner

import android.os.UserManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BypassPinsTest {
    @Test
    fun `users and the clock are pinned`() {
        val pins = bypassRestrictions(36)
        assertTrue(UserManager.DISALLOW_ADD_USER in pins)
        assertTrue(UserManager.DISALLOW_USER_SWITCH in pins)
        assertTrue(UserManager.DISALLOW_CONFIG_DATE_TIME in pins)
        assertTrue("no_add_private_profile" in pins)
        assertFalse("Android 14 has no private space", "no_add_private_profile" in bypassRestrictions(34))
    }

    @Test
    fun `the ways to save a broken phone stay open`() {
        val rescue = setOf(
            UserManager.DISALLOW_FACTORY_RESET,
            UserManager.DISALLOW_DEBUGGING_FEATURES,
            UserManager.DISALLOW_SAFE_BOOT,
        )
        assertEquals(emptySet<String>(), bypassRestrictions(36) intersect rescue)
    }
}
