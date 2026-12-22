// What the device owner installs for the app store: kuhy's own signed apps.

package com.kuhy.focus_owner

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StoreInstallCheckTest {
    private fun may(theirs: Set<String>?, ours: Set<String>? = setOf("kuhy")) =
        StoreInstallProvider.mayInstall(theirs, ours)

    @Test
    fun `an app signed with the same key goes in`() = assertTrue(may(setOf("kuhy")))

    @Test
    fun `another key, no key or a second signer does not`() {
        assertFalse(may(setOf("other")))
        assertFalse(may(null))
        assertFalse(may(setOf("kuhy", "other")))
        assertFalse(may(null, null))
    }
}
