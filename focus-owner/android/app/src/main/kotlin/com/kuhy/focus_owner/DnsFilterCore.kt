package com.kuhy.focus_owner

/** Where an unblocked query goes: the DNS of the underlying network. null = no answer. */
internal fun interface DnsUpstream {
    fun forward(query: ByteArray): ByteArray?
}

/**
 * One TUN packet in, the packet to write back out (or null for none).
 *
 * Blocked names are answered here with NXDOMAIN and no network involved.
 * Everything else is handed to [upstream]; when it has no answer (no
 * underlying DNS, timeouts) the client gets SERVFAIL, never a made-up IP and
 * never a hardcoded resolver.
 */
internal class DnsFilterCore(
    private val blocklist: DnsBlocklist,
    private val upstream: DnsUpstream,
    private val dnsAddress: Int,
    private val mtu: Int = 1500,
) {
    fun handle(packet: ByteArray, length: Int): ByteArray? {
        val ip = parseIpv4(packet, length) ?: return null
        if (ip.dst != dnsAddress) return null
        if (ip.protocol == PROTO_TCP) return buildTcpReset(packet, ip)
        val query = udpPayloadTo(packet, ip, DNS_PORT) ?: return null
        val srcPort = udpSourcePort(packet, ip)
        val answer = answer(query) ?: return null
        return buildUdpPacket(ip.dst, ip.src, DNS_PORT, srcPort, answer)
    }

    /** The DNS reply to [query], or null when it is not something to answer. */
    fun answer(query: ByteArray): ByteArray? {
        val q = parseDnsQuery(query) ?: return null
        if (blocklist.isBlocked(q.name)) return dnsReply(query, q, RCODE_NXDOMAIN)
        val reply = upstream.forward(query) ?: return dnsReply(query, q, RCODE_SERVFAIL)
        // A reply that cannot fit one TUN packet would be dropped by the
        // kernel; TC makes the client retry (and fail over) rather than hang.
        if (IPV4_HEADER_LEN + UDP_HEADER_BYTES + reply.size > mtu) {
            return dnsReply(query, q, RCODE_NOERROR, truncated = true)
        }
        return reply
    }

    companion object {
        const val DNS_PORT = 53
        private const val UDP_HEADER_BYTES = 8
    }
}
