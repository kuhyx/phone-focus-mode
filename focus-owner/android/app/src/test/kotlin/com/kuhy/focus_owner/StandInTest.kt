// What the shell stand-in reads from the app while the app has no role.

package com.kuhy.focus_owner

import org.junit.Assert.assertEquals
import org.junit.Test

class StandInTest {
    @Test
    fun `without the role the hide list is printed, sorted and closed`() {
        assertEquals(
            listOf("owner 0", "list 1", "usb 0", "hide a.b", "hide c.d", "end"),
            StandInList.lines(owner = false, hide = setOf("c.d", "a.b")),
        )
    }

    @Test
    fun `a banned app is named for the shell before the list is closed`() {
        assertEquals(
            listOf("owner 0", "list 1", "usb 0", "hide a.b", "remove a.b", "end"),
            StandInList.lines(owner = false, hide = setOf("a.b"), remove = listOf("a.b")),
        )
    }

    @Test
    fun `the answer to the shell has each line on its own between the quotes`() {
        assertEquals("\nowner 0\nend\n", StandInList.answer(listOf("owner 0", "end")))
    }

    @Test
    fun `no pass yet is not the same as nothing to hide`() {
        assertEquals(listOf("owner 0", "list 0", "usb 0", "end"), StandInList.lines(owner = false, hide = null))
        assertEquals(listOf("owner 0", "list 1", "usb 0", "end"), StandInList.lines(owner = false, hide = emptySet()))
    }

    @Test
    fun `every listed app blocked is a hold, whenever the list changed`() {
        assertEquals(Blocks.HOLD, StandInList.blocks(setOf("a.b", "c.d"), 0) { false })
        assertEquals(Blocks.HOLD, StandInList.blocks(setOf("a.b"), Long.MAX_VALUE) { false })
        assertEquals(Blocks.HOLD, StandInList.blocks(emptySet(), Long.MAX_VALUE) { true })
    }

    @Test
    fun `one open app is pending while the script may still get to it, then open`() {
        val open = { app: String -> app == "a.b" }
        val hide = setOf("a.b", "c.d")
        assertEquals(Blocks.PENDING, StandInList.blocks(hide, 0, open))
        assertEquals(Blocks.PENDING, StandInList.blocks(hide, StandInList.PENDING_MS - 1, open))
        assertEquals(Blocks.OPEN, StandInList.blocks(hide, StandInList.PENDING_MS, open))
    }

    @Test
    fun `a clock set back does not keep an open app pending, and no list is no hold`() {
        assertEquals(Blocks.OPEN, StandInList.blocks(setOf("a.b"), -1) { true })
        assertEquals(Blocks.OPEN, StandInList.blocks(null, 0) { false })
    }

    @Test
    fun `with the role the shell is told to let go`() {
        assertEquals("owner 1", StandInList.lines(owner = true, hide = setOf("a.b")).first())
    }

    @Test
    fun `an open USB lease and tethering to end are printed`() {
        assertEquals(
            listOf("owner 1", "list 1", "usb 1", "cut wifi", "end"),
            StandInList.lines(owner = true, hide = emptySet(), usb = true, cut = listOf("wifi")),
        )
    }

    @Test
    fun `tethering of any other kind than USB is for the script to end`() {
        assertEquals(emptyList<String>(), UsbTether.toCut(listOf("ncm0", "rndis0", "usb0")))
        assertEquals(listOf("wifi", "bluetooth"), UsbTether.toCut(listOf("ncm0", "wlan1", "ap_br_wlan2", "bt-pan")))
    }

    @Test
    fun `an interface that Android still names but that is down shares nothing`() {
        val named = listOf("ncm0", "wlan2", "bt-pan")
        assertEquals(listOf("wlan2"), UsbTether.stillUp(named) { it == "wlan2" })
        assertEquals(named, UsbTether.stillUp(named) { error("no answer") })
    }
}
