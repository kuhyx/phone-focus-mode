package com.kuhy.focus_owner

/**
 * The domain rules the DNS filter applies, both kinds from the policy asset:
 *
 *  - [domains]: the domain and every subdomain (`allegro.pl` also blocks
 *    `www.allegro.pl`, `a.b.allegro.pl`);
 *  - [exactHosts]: that one host only (`www.facebook.com` leaves the
 *    Messenger app's `graph.facebook.com` alone).
 *
 * Names are compared lowercase without a trailing dot.
 */
internal class DnsBlocklist(domains: Collection<String>, exactHosts: Collection<String>) {
    private val domains = domains.mapTo(HashSet()) { normalize(it) }
    private val exactHosts = exactHosts.mapTo(HashSet()) { normalize(it) }

    val size: Int get() = domains.size + exactHosts.size

    /** Whether a query for [name] is answered locally instead of forwarded. */
    fun isBlocked(name: String): Boolean {
        val n = normalize(name)
        if (n.isEmpty()) return false
        if (n in exactHosts) return true
        var suffix = n
        while (true) {
            if (suffix in domains) return true
            val dot = suffix.indexOf('.')
            if (dot < 0) return false
            suffix = suffix.substring(dot + 1)
        }
    }

    private companion object {
        fun normalize(host: String): String = host.trim().trimEnd('.').lowercase()
    }
}
