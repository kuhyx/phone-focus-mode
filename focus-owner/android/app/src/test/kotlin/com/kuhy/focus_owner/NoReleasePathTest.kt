// Focus mode has no off switch in the app (kuhy, 2026-12-29: "no unlock
// method"). A button that gave up device ownership ended it in two taps, and
// only a phone without accounts can get the ownership back.

package com.kuhy.focus_owner

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NoReleasePathTest {
    /** Calls only: a comment may name the API it warns about. */
    private val giveUp = Regex("""\.(clearDeviceOwnerApp|clearProfileOwner|removeActiveAdmin)\b|releaseDeviceOwner""")

    @Test
    fun `no source gives up device ownership`() {
        val sources = File("src").walk().filter {
            it.isFile && it.extension in setOf("kt", "java") && "/test/" !in it.invariantSeparatorsPath
        }.toList()
        assertTrue(sources.any { it.name == "DevicePolicyBridge.kt" })
        assertEquals(emptyList<String>(), sources.filter { giveUp.containsMatchIn(it.readText()) }.map { it.name })
    }
}
