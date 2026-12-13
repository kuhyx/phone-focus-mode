package com.kuhy.focus_owner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SevenSwitchTest {
    @Test
    fun firstDateIsKept() {
        assertEquals("2027-01-20", SevenSwitch.merge(null, "2027-01-20"))
    }

    @Test
    fun earlierDateWinsLaterIsIgnored() {
        assertEquals("2027-01-19", SevenSwitch.merge("2027-01-20", "2027-01-19"))
        assertEquals("2027-01-20", SevenSwitch.merge("2027-01-20", "2027-01-25"))
    }

    @Test
    fun invalidSignalChangesNothing() {
        assertEquals("2027-01-20", SevenSwitch.merge("2027-01-20", "garbage"))
        assertEquals("2027-01-20", SevenSwitch.merge("2027-01-20", null))
        assertNull(SevenSwitch.merge(null, "2027-02-30"))
    }

    @Test
    fun corruptStoredValueIsReplaced() {
        assertEquals("2027-01-20", SevenSwitch.merge("nope", " 2027-01-20 "))
    }

    @Test
    fun activeFromTheDateOn() {
        assertFalse(SevenSwitch.isActive(null, "2027-01-20"))
        assertFalse(SevenSwitch.isActive("2027-01-20", "2027-01-19"))
        assertTrue(SevenSwitch.isActive("2027-01-20", "2027-01-20"))
        assertTrue(SevenSwitch.isActive("2027-01-20", "2027-03-01"))
        assertFalse(SevenSwitch.isActive("junk", "2027-03-01"))
    }

    @Test
    fun windowMovesOnlyWhenActiveAndConfigured() {
        val window = CurfewWindow(22 * 60 + 30, 5 * 60, 22 * 60)
        assertEquals(22 * 60 + 30, window.withSevenSwitch(false).startMinutes)
        val seven = window.withSevenSwitch(true)
        assertEquals(22 * 60, seven.startMinutes)
        assertTrue(seven.contains(22 * 60 + 10))
        assertFalse(window.contains(22 * 60 + 10))
        val plain = CurfewWindow(22 * 60 + 30, 5 * 60)
        assertEquals(plain, plain.withSevenSwitch(true))
    }

    @Test
    fun parserReadsSevenStart() {
        val p = EnforcementFixtures.policy(
            curfew = """{"start":"22:30","end":"05:00","seven_start":"22:00"}""",
        )
        assertEquals(CurfewWindow(22 * 60 + 30, 5 * 60, 22 * 60), p.curfew)
        assertNull(EnforcementFixtures.policy().curfew!!.sevenStartMinutes)
    }

    @Test
    fun shippedAssetStartsAt2230And2200AfterSeven() {
        var dir: File? = File("").absoluteFile
        var asset: File? = null
        while (dir != null && asset == null) {
            asset = File(dir, "focus-owner/assets/policy.json").takeIf { it.isFile }
            dir = dir.parentFile
        }
        val curfew = FocusPolicy.loadFile(asset!!).curfew!!
        assertEquals(CurfewWindow(22 * 60 + 30, 5 * 60, 22 * 60), curfew)
    }
}
