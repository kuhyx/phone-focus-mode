package com.kuhy.focus_owner

/**
 * IPv4 / UDP / TCP framing for the DNS filter's TUN: pure byte work, no
 * Android types, so it is unit-tested directly.
 *
 * The TUN hands over whole IP packets. Only UDP to port 53 is answered; a TCP
 * packet to the fake DNS address gets a reset so a client that tries DNS over
 * TCP or TLS (Private DNS validation) fails at once instead of timing out.
 */
internal const val PROTO_TCP = 6
internal const val PROTO_UDP = 17
internal const val IPV4_HEADER_LEN = 20
private const val UDP_HEADER_LEN = 8
private const val TCP_HEADER_LEN = 20
private const val TCP_FLAG_RST = 0x04
private const val TCP_FLAG_SYN = 0x02
private const val TCP_FLAG_FIN = 0x01
private const val TCP_FLAG_ACK = 0x10

/** The fields of an IPv4 header the filter needs. Addresses are big-endian ints. */
internal class Ipv4Header(val src: Int, val dst: Int, val protocol: Int, val headerLen: Int, val totalLen: Int)

/** An IPv4 address as a big-endian int. */
internal fun ipv4(a: Int, b: Int, c: Int, d: Int): Int = (a shl 24) or (b shl 16) or (c shl 8) or d

private fun ByteArray.u8(i: Int): Int = this[i].toInt() and 0xFF
private fun ByteArray.u16(i: Int): Int = (u8(i) shl 8) or u8(i + 1)
private fun ByteArray.u32(i: Int): Int = (u16(i) shl 16) or u16(i + 2)

private fun ByteArray.put16(i: Int, v: Int) {
    this[i] = (v shr 8).toByte()
    this[i + 1] = v.toByte()
}

private fun ByteArray.put32(i: Int, v: Int) {
    put16(i, v ushr 16)
    put16(i + 2, v and 0xFFFF)
}

/** Parses an unfragmented IPv4 header; null for anything else (IPv6, fragments, runts). */
internal fun parseIpv4(buf: ByteArray, len: Int): Ipv4Header? {
    if (len < IPV4_HEADER_LEN || len > buf.size) return null
    if (buf.u8(0) shr 4 != 4) return null
    val headerLen = (buf.u8(0) and 0x0F) * 4
    val total = buf.u16(2)
    if (headerLen < IPV4_HEADER_LEN || total < headerLen || total > len) return null
    // More-fragments flag or a fragment offset: the L4 header may be missing.
    if (buf.u16(6) and 0x3FFF != 0) return null
    return Ipv4Header(buf.u32(12), buf.u32(16), buf.u8(9), headerLen, total)
}

/** The UDP payload of [ip] when it is UDP to [port]; null otherwise. */
internal fun udpPayloadTo(buf: ByteArray, ip: Ipv4Header, port: Int): ByteArray? {
    if (ip.protocol != PROTO_UDP || ip.totalLen < ip.headerLen + UDP_HEADER_LEN) return null
    if (buf.u16(ip.headerLen + 2) != port) return null
    val udpLen = buf.u16(ip.headerLen + 4)
    if (udpLen < UDP_HEADER_LEN || ip.headerLen + udpLen > ip.totalLen) return null
    val start = ip.headerLen + UDP_HEADER_LEN
    return buf.copyOfRange(start, ip.headerLen + udpLen)
}

/** The UDP source port of [ip] (call only after [udpPayloadTo] accepted it). */
internal fun udpSourcePort(buf: ByteArray, ip: Ipv4Header): Int = buf.u16(ip.headerLen)

/** RFC 1071 ones-complement sum of [len] bytes, folded to 16 bits, starting from [seed]. */
internal fun onesComplementSum(buf: ByteArray, off: Int, len: Int, seed: Int = 0): Int {
    var sum = seed.toLong()
    var i = off
    val end = off + len
    while (i + 1 < end) {
        sum += buf.u16(i)
        i += 2
    }
    if (i < end) sum += buf.u8(i) shl 8
    while (sum shr 16 != 0L) sum = (sum and 0xFFFF) + (sum shr 16)
    return sum.toInt()
}

private fun pseudoHeaderSum(src: Int, dst: Int, protocol: Int, l4Len: Int): Int {
    var sum = (src ushr 16) + (src and 0xFFFF) + (dst ushr 16) + (dst and 0xFFFF) + protocol + l4Len
    while (sum shr 16 != 0) sum = (sum and 0xFFFF) + (sum shr 16)
    return sum
}

private fun writeIpv4Header(out: ByteArray, src: Int, dst: Int, protocol: Int, total: Int) {
    out[0] = 0x45
    out.put16(2, total)
    out[8] = 64 // TTL
    out[9] = protocol.toByte()
    out.put32(12, src)
    out.put32(16, dst)
    out.put16(10, onesComplementSum(out, 0, IPV4_HEADER_LEN).inv() and 0xFFFF)
}

/** A complete IPv4/UDP packet carrying [payload], with both checksums filled in. */
internal fun buildUdpPacket(src: Int, dst: Int, srcPort: Int, dstPort: Int, payload: ByteArray): ByteArray {
    val udpLen = UDP_HEADER_LEN + payload.size
    val out = ByteArray(IPV4_HEADER_LEN + udpLen)
    writeIpv4Header(out, src, dst, PROTO_UDP, out.size)
    out.put16(IPV4_HEADER_LEN, srcPort)
    out.put16(IPV4_HEADER_LEN + 2, dstPort)
    out.put16(IPV4_HEADER_LEN + 4, udpLen)
    payload.copyInto(out, IPV4_HEADER_LEN + UDP_HEADER_LEN)
    val sum = onesComplementSum(out, IPV4_HEADER_LEN, udpLen, pseudoHeaderSum(src, dst, PROTO_UDP, udpLen))
    // A computed zero is sent as all ones (RFC 768): zero means "no checksum".
    out.put16(IPV4_HEADER_LEN + 6, (sum.inv() and 0xFFFF).let { if (it == 0) 0xFFFF else it })
    return out
}

/**
 * The reset that answers a TCP packet to the fake DNS address (RFC 793), or
 * null when [ip] is not TCP or is itself a reset.
 */
internal fun buildTcpReset(buf: ByteArray, ip: Ipv4Header): ByteArray? {
    if (ip.protocol != PROTO_TCP || ip.totalLen < ip.headerLen + TCP_HEADER_LEN) return null
    val t = ip.headerLen
    val flags = buf.u8(t + 13)
    if (flags and TCP_FLAG_RST != 0) return null
    val dataOffset = (buf.u8(t + 12) shr 4) * 4
    val payloadLen = (ip.totalLen - t - dataOffset).coerceAtLeast(0)
    val out = ByteArray(IPV4_HEADER_LEN + TCP_HEADER_LEN)
    writeIpv4Header(out, ip.dst, ip.src, PROTO_TCP, out.size)
    val o = IPV4_HEADER_LEN
    out.put16(o, buf.u16(t + 2))
    out.put16(o + 2, buf.u16(t))
    out[o + 12] = (TCP_HEADER_LEN / 4 shl 4).toByte()
    if (flags and TCP_FLAG_ACK != 0) {
        out.put32(o + 4, buf.u32(t + 8))
        out[o + 13] = TCP_FLAG_RST.toByte()
    } else {
        val seqLen = payloadLen + (if (flags and TCP_FLAG_SYN != 0) 1 else 0) +
            (if (flags and TCP_FLAG_FIN != 0) 1 else 0)
        out.put32(o + 8, buf.u32(t + 4) + seqLen)
        out[o + 13] = (TCP_FLAG_RST or TCP_FLAG_ACK).toByte()
    }
    val sum = onesComplementSum(out, o, TCP_HEADER_LEN, pseudoHeaderSum(ip.dst, ip.src, PROTO_TCP, TCP_HEADER_LEN))
    out.put16(o + 16, sum.inv() and 0xFFFF)
    return out
}
