// Which apps stay outside the DNS filter, and what has to happen when the
// sweep brings one of them back.

package com.kuhy.focus_owner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilterExemptionsTest {
    private val done = mutableListOf<String>()

    private fun restored(
        vararg packages: String,
        start: (String) -> Unit = { done += "started ${messengerService(it)}" },
    ) = reviveMessengers(packages.toList(), start) { app, error -> done += "$app failed: ${error.message}" }

    @Test
    fun onlyTheStoreFinanseAndHisTwoMessengersAreExempt() {
        assertEquals(
            listOf(
                "com.kuhy.app_store",
                "com.kuhy.personal_finance",
                "io.itch.kuhyx.messenger",
                "io.itch.kuhyx.unified",
            ),
            FILTER_EXEMPT,
        )
    }

    @Test
    fun onlyANewUidOfAnExemptAppNeedsANewTunnel() {
        val exempt = setOf(10157)
        assertTrue(needsNewExemption("io.itch.kuhyx.unified", 10158, exempt))
        assertFalse(needsNewExemption("io.itch.kuhyx.unified", 10157, exempt))
        assertFalse(needsNewExemption("com.facebook.orca", 10159, exempt))
        assertFalse(needsNewExemption(null, 10158, exempt))
    }

    @Test
    fun eachMessengerStartsWhenItIsShownAgain() {
        restored("org.other", "io.itch.kuhyx.messenger")
        restored("io.itch.kuhyx.unified")
        assertEquals(
            listOf(
                "started io.itch.kuhyx.messenger.MessengerService",
                "started io.itch.kuhyx.unified.MessengerService",
            ),
            done,
        )
    }

    @Test
    fun otherAppsStartNothing() {
        restored("com.kuhy.app_store", "com.facebook.orca")
        assertEquals(emptyList<String>(), done)
    }

    @Test
    fun aFailedStartIsReportedAndDoesNotStopTheOther() {
        restored("io.itch.kuhyx.messenger", "io.itch.kuhyx.unified") {
            if (it == "io.itch.kuhyx.messenger") error("not allowed")
            done += "started $it"
        }
        assertEquals(
            listOf("io.itch.kuhyx.messenger failed: not allowed", "started io.itch.kuhyx.unified"),
            done,
        )
    }
}
