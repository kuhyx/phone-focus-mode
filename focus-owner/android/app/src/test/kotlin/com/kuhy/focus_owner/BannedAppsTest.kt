// Which apps are uninstalled on sight, read from the policy that ships in the app.

package com.kuhy.focus_owner

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BannedAppsTest {
    private val policy = FocusPolicy.loadFile(
        listOf("../../assets/policy.json", "../assets/policy.json", "assets/policy.json").map(::File).first { it.exists() },
    )

    @Test
    fun `food delivery is banned, and so is every app of a platform`() {
        for (app in listOf("com.ubercab.eats", "com.glovo", "com.wolt.android", "com.restaumatic.kebab_inn_production")) {
            assertTrue(app, policy.isBanned(app))
        }
    }

    @Test
    fun `other apps and names that only look alike stay`() {
        for (app in listOf("com.glovofake", "pl.allegro", "org.mozilla.fennec_fdroid", "com.kuhy.workout_app")) {
            assertFalse(app, policy.isBanned(app))
        }
    }

    @Test
    fun `an app that may run is never banned, whatever the list says`() {
        val allowed = policy.allowedPackages.first()
        assertFalse(policy.copy(bannedPackages = setOf(allowed, "com.kuhy")).isBanned(allowed))
        assertFalse(policy.copy(bannedPackages = setOf("com.kuhy")).isBanned("com.kuhy.focus_owner"))
    }

    @Test
    fun `a policy from before the list bans nothing`() {
        assertEquals(emptySet<String>(), FocusPolicy.parse(MINIMAL).bannedPackages)
    }

    private companion object {
        const val MINIMAL = """{"schema_version":1,"home":{"radius_m":1,"hysteresis_m":1},"allowed_packages":[],
            "night_allowed_packages":[],"never_disable_prefixes":[],"workout_unblock_domains":[],"launcher_package":null}"""
    }
}
