package com.kuhy.focus_owner

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsFilterCoreTest {
    private val client = ipv4(10, 111, 222, 1)
    private val dns = ipv4(10, 111, 222, 2)
    private val list = DnsBlocklist(listOf("allegro.pl", "pyszne.pl"), listOf("www.facebook.com"))

    private fun query(name: String, id: Int = 0x1234, qtype: Int = 1): ByteArray {
        val out = mutableListOf(
            (id shr 8).toByte(), id.toByte(), 0x01, 0x00, 0, 1, 0, 0, 0, 0, 0, 0,
        )
        for (label in name.split('.')) {
            out.add(label.length.toByte())
            label.forEach { out.add(it.code.toByte()) }
        }
        out.addAll(listOf(0, (qtype shr 8).toByte(), qtype.toByte(), 0, 1))
        return out.toByteArray()
    }

    private fun core(upstream: DnsUpstream = DnsUpstream { null }) = DnsFilterCore(list, upstream, dns)

    @Test
    fun `domain rules cover the domain and every subdomain`() {
        assertTrue(list.isBlocked("allegro.pl"))
        assertTrue(list.isBlocked("WWW.Allegro.pl."))
        assertTrue(list.isBlocked("a.b.pyszne.pl"))
        assertFalse(list.isBlocked("notallegro.pl"))
        assertFalse(list.isBlocked("pl"))
    }

    @Test
    fun `exact hosts block only that host`() {
        assertTrue(list.isBlocked("www.facebook.com"))
        assertFalse(list.isBlocked("graph.facebook.com"))
        assertFalse(list.isBlocked("facebook.com"))
        assertFalse(list.isBlocked("x.www.facebook.com"))
    }

    @Test
    fun `parses the question name lowercase`() {
        val q = parseDnsQuery(query("WWW.Allegro.PL"))
        assertNotNull(q)
        assertEquals("www.allegro.pl", q!!.name)
        assertEquals(0x1234, q.id)
        assertNull(parseDnsQuery(ByteArray(5)))
    }

    @Test
    fun `blocked query is answered NXDOMAIN locally with the same id`() {
        val reply = core().answer(query("www.allegro.pl"))!!
        assertEquals(0x12, reply[0].toInt())
        assertEquals(0x81.toByte(), reply[2]) // QR + RD
        assertEquals(RCODE_NXDOMAIN, reply[3].toInt() and 0x0F)
        assertEquals(0, reply[7].toInt()) // no answers
    }

    @Test
    fun `unblocked query is forwarded untouched and its reply returned`() {
        var seen: ByteArray? = null
        val upstreamReply = byteArrayOf(0x12, 0x34, -0x80, 0, 0, 1, 0, 1, 0, 0, 0, 0)
        val c = core { q -> seen = q; upstreamReply }
        val q = query("google.com")
        assertArrayEquals(upstreamReply, c.answer(q))
        assertArrayEquals(q, seen)
    }

    @Test
    fun `no upstream answer is SERVFAIL`() {
        val reply = core().answer(query("google.com"))!!
        assertEquals(RCODE_SERVFAIL, reply[3].toInt() and 0x0F)
    }

    @Test
    fun `oversized upstream reply is cut to a TC reply`() {
        val big = ByteArray(2000)
        val reply = core { big }.answer(query("google.com"))!!
        assertEquals(0x02, reply[2].toInt() and 0x02)
    }

    private fun udp(payload: ByteArray, srcPort: Int = 40000) = buildUdpPacket(client, dns, srcPort, 53, payload)

    @Test
    fun `packet round trip swaps addresses and ports with valid checksums`() {
        val pkt = udp(query("allegro.pl"))
        val out = core().handle(pkt, pkt.size)!!
        val ip = parseIpv4(out, out.size)!!
        assertEquals(dns, ip.src)
        assertEquals(client, ip.dst)
        assertEquals(40000, udpSourcePortDst(out))
        // A correct IPv4 header sums to 0xFFFF; UDP with its pseudo header too.
        assertEquals(0xFFFF, onesComplementSum(out, 0, 20))
        val udpLen = out.size - 20
        val seed = (dns ushr 16) + (dns and 0xFFFF) + (client ushr 16) + (client and 0xFFFF) + PROTO_UDP + udpLen
        assertEquals(0xFFFF, onesComplementSum(out, 20, udpLen, seed))
    }

    private fun udpSourcePortDst(p: ByteArray) = ((p[22].toInt() and 0xFF) shl 8) or (p[23].toInt() and 0xFF)

    @Test
    fun `other destinations and ports are dropped, tcp gets a reset`() {
        val other = buildUdpPacket(client, ipv4(8, 8, 8, 8), 1, 53, query("a.com"))
        assertNull(core().handle(other, other.size))
        val wrongPort = buildUdpPacket(client, dns, 1, 5353, query("a.com"))
        assertNull(core().handle(wrongPort, wrongPort.size))
        val syn = ByteArray(40)
        syn[0] = 0x45; syn[3] = 40; syn[9] = PROTO_TCP.toByte()
        dns.let { for (i in 0..3) syn[16 + i] = (it ushr (24 - 8 * i)).toByte() }
        syn[12] = 10; syn[20] = 0x9C.toByte(); syn[21] = 0x40; syn[23] = 53 // :53
        syn[32] = 0x50; syn[33] = 0x02 // SYN
        val rst = core().handle(syn, syn.size)!!
        assertEquals(PROTO_TCP, rst[9].toInt())
        assertEquals(0x14, rst[33].toInt()) // RST+ACK
    }
}
