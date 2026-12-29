// A home set in the wrong place reads as AWAY for ever, so a set home is not for the screen to move.

package com.kuhy.focus_owner

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLocationStoreTest {
    @Test
    fun `the button sets home once`() {
        assertTrue(mayWriteHome(hasHome = false, move = false))
        assertFalse(mayWriteHome(hasHome = true, move = false))
    }

    @Test
    fun `the PC can move it`() = assertTrue(mayWriteHome(hasHome = true, move = true))
}
