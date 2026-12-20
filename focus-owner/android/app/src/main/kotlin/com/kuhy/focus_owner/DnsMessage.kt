package com.kuhy.focus_owner

/**
 * The DNS wire format as far as the filter needs it: read the one question of
 * a query, and build the short answers the filter gives itself (NXDOMAIN,
 * SERVFAIL, truncated). Pure bytes, unit-tested directly.
 */
internal const val RCODE_NOERROR = 0
internal const val RCODE_SERVFAIL = 2
internal const val RCODE_NXDOMAIN = 3
private const val HEADER_LEN = 12
private const val MAX_NAME_LEN = 253
private const val MAX_LABEL_LEN = 63
private const val FLAG_QR = 0x8000
private const val FLAG_TC = 0x0200
private const val FLAG_RA = 0x0080
private const val OPCODE_AND_RD = 0x7900

/** The single question of a query. [end] is the offset just past it. */
internal class DnsQuestion(val id: Int, val name: String, val qtype: Int, val end: Int)

private fun ByteArray.u16(i: Int): Int = ((this[i].toInt() and 0xFF) shl 8) or (this[i + 1].toInt() and 0xFF)

/**
 * Reads the question of a standard query; null for anything else (a reply,
 * another opcode, no or several questions, a compressed or overlong name).
 * The name comes back lowercase, without a trailing dot.
 */
internal fun parseDnsQuery(p: ByteArray): DnsQuestion? {
    if (p.size < HEADER_LEN + 5) return null
    val flags = p.u16(2)
    if (flags and FLAG_QR != 0 || (flags shr 11) and 0x0F != 0) return null
    if (p.u16(4) != 1) return null
    val name = StringBuilder()
    var i = HEADER_LEN
    while (true) {
        if (i >= p.size) return null
        val n = p[i].toInt() and 0xFF
        i++
        if (n == 0) break
        if (n > MAX_LABEL_LEN || i + n > p.size) return null
        if (name.isNotEmpty()) name.append('.')
        for (k in 0 until n) name.append((p[i + k].toInt() and 0xFF).toChar().lowercaseChar())
        if (name.length > MAX_NAME_LEN) return null
        i += n
    }
    if (i + 4 > p.size) return null
    return DnsQuestion(p.u16(0), name.toString(), p.u16(i), i + 4)
}

/**
 * A reply to [query] that carries no answer, only [rcode]: the question
 * echoed, recursion flags kept, no records. [truncated] sets TC so the
 * client retries over TCP (which the filter refuses, so it falls back).
 */
internal fun dnsReply(query: ByteArray, q: DnsQuestion, rcode: Int, truncated: Boolean = false): ByteArray {
    val out = ByteArray(q.end)
    query.copyInto(out, 0, 0, q.end)
    val flags = FLAG_QR or (query.u16(2) and OPCODE_AND_RD) or FLAG_RA or
        (if (truncated) FLAG_TC else 0) or rcode
    out[2] = (flags shr 8).toByte()
    out[3] = flags.toByte()
    for (i in 6 until HEADER_LEN) out[i] = 0 // no answer / authority / additional
    return out
}
