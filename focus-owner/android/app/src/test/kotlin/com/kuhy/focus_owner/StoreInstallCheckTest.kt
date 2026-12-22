// What the device owner installs for the app store: kuhy's own signed apps, never itself.

package com.kuhy.focus_owner

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StoreInstallCheckTest {
    private val self = "com.kuhy.focus_owner"
    private fun may(pkg: String, theirs: Set<String>?, ours: Set<String>? = setOf("kuhy")) =
        StoreInstallProvider.mayInstall(pkg, self, theirs, ours)

    @Test
    fun `an app signed with the same key goes in`() = assertTrue(may("com.kuhy.home_guard", setOf("kuhy")))

    @Test
    fun `another key, no key or a second signer does not`() {
        assertFalse(may("com.kuhy.home_guard", setOf("other")))
        assertFalse(may("com.kuhy.home_guard", null))
        assertFalse(may("com.kuhy.home_guard", setOf("kuhy", "other")))
        assertFalse(may("com.kuhy.home_guard", null, null))
    }

    @Test
    fun `the device owner itself is refused`() = assertFalse(may(self, setOf("kuhy")))
}
