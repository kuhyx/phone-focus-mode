// What the shell stand-in reads from the app while the app has no role.

package com.kuhy.focus_owner

import org.junit.Assert.assertEquals
import org.junit.Test

class StandInTest {
    @Test
    fun `without the role the hide list is printed, sorted and closed`() {
        assertEquals(
            listOf("owner 0", "list 1", "hide a.b", "hide c.d", "end"),
            StandInList.lines(owner = false, hide = setOf("c.d", "a.b")),
        )
    }

    @Test
    fun `no pass yet is not the same as nothing to hide`() {
        assertEquals(listOf("owner 0", "list 0", "end"), StandInList.lines(owner = false, hide = null))
        assertEquals(listOf("owner 0", "list 1", "end"), StandInList.lines(owner = false, hide = emptySet()))
    }

    @Test
    fun `with the role the shell is told to let go`() {
        assertEquals("owner 1", StandInList.lines(owner = true, hide = setOf("a.b")).first())
    }
}
