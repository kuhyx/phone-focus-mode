// The device owner forbids changing Private DNS once the DNS filter is the
// pinned VPN: a user-set hostname would send DNS-over-TLS around the filter.

package com.kuhy.focus_owner

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivateDnsConfigBlockTest {
    private fun policy(vpn: String, host: String = "") =
        FocusPolicy.parse(
            """
            {
              "schema_version": 1,
              "home": {"latitude": 52.2297, "longitude": 21.0122, "radius_m": 150.0, "hysteresis_m": 30.0},
              "curfew": null,
              "launcher_package": "com.launcher",
              "allowed_packages": ["com.launcher"],
              "night_allowed_packages": ["com.launcher"],
              "never_disable_prefixes": [],
              "workout_unblock_domains": [],
              "browser_packages": [],
              "always_on_vpn_package": "$vpn",
              "private_dns_host": "$host"
            }
            """.trimIndent(),
        )

    @Test
    fun `blocked when the vpn is pinned and no host is`() {
        assertTrue(blocksPrivateDnsConfig(policy("com.kuhy.focus_owner")))
    }

    @Test
    fun `not blocked without a pinned vpn`() {
        assertFalse(blocksPrivateDnsConfig(policy("")))
    }

    @Test
    fun `not blocked when a private dns host is pinned here`() {
        assertFalse(blocksPrivateDnsConfig(policy("com.kuhy.focus_owner", "dns.example")))
    }

    @Test
    fun `not blocked without a policy`() {
        assertFalse(blocksPrivateDnsConfig(null))
    }
}
