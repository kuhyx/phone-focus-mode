// Which apps stay outside the DNS filter, and what has to happen when the
// sweep brings one of them back.

package com.kuhy.focus_owner

import org.junit.Assert.assertEquals
import org.junit.Test

class FilterExemptionsTest {
    private val done = mutableListOf<String>()

    private fun restored(vararg packages: String, start: () -> Unit = { done += "started" }) =
        reviveMessenger(packages.toList(), start) { done += "failed: ${it.message}" }

    @Test
    fun onlyTheStoreAndHisMessengerAreExempt() {
        assertEquals(listOf("com.kuhy.app_store", "io.itch.kuhyx.messenger"), FILTER_EXEMPT)
    }

    @Test
    fun messengerStartsWhenItIsShownAgain() {
        restored("org.other", "io.itch.kuhyx.messenger")
        assertEquals(listOf("started"), done)
    }

    @Test
    fun otherAppsStartNothing() {
        restored("com.kuhy.app_store", "com.facebook.orca")
        assertEquals(emptyList<String>(), done)
    }

    @Test
    fun aFailedStartIsReportedAndDoesNotStopThePass() {
        restored("io.itch.kuhyx.messenger") { error("not allowed") }
        assertEquals(listOf("failed: not allowed"), done)
    }
}
