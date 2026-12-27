package com.kuhy.focus_owner

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** What the PC may ask over the control connection. */
internal sealed interface LinkOrder {
    /** Answer, so both ends know the line still works. */
    data object Ping : LinkOrder

    /** The PC's answer to this phone's own ping: hearing it is all it is for. */
    data object Pong : LinkOrder

    /** Dial in again as [stream] and join it to the phone's own loopback [port]. */
    data class Open(val stream: String, val port: Int) : LinkOrder

    /** Switch wireless debugging on and say which ports answer, or `away` without Wi-Fi: adb is off after a reboot. */
    data object Wake : LinkOrder

    /** Switch wireless debugging off again. */
    data object Rest : LinkOrder
}

/**
 * The pure half of [PhoneLink]: signing and parsing, byte-compatible with
 * `phone_link/relay.py`. Kept free of Android so it is unit-testable.
 */
internal object PhoneLinkProtocol {
    const val ADB_PORT = 5555

    /** Not a port of the phone: it stands for [PhoneTest], which needs no adb. */
    const val TEST_PORT = 8148

    /** The same as [TEST_PORT], but the call goes over mobile data, also while the phone is on Wi-Fi. */
    const val MOBILE_TEST_PORT = 8149

    /** Where Android puts wireless debugging; the port changes at each start. */
    val WIRELESS_PORTS = 30_000..50_000

    private val BACKOFF_S = listOf(0L, 1L, 2L, 5L, 10L)
    private val STREAM = Regex("[0-9]{1,18}")
    private val UNPRINTABLE = Regex("[^ -~]+")

    /** Whether [port] stands for [PhoneTest]. */
    fun isTest(port: Int): Boolean = port == TEST_PORT || port == MOBILE_TEST_PORT

    /** Only adb's own ports and the test ones: the link must not open the rest of the phone. */
    fun allowsPort(port: Int): Boolean = port == ADB_PORT || isTest(port) || port in WIRELESS_PORTS

    /** One line from the PC, or null for anything unknown or not allowed. */
    fun parse(line: String): LinkOrder? {
        val words = line.trim().split(" ")
        return when {
            words == listOf("ping") -> LinkOrder.Ping
            words == listOf("pong") -> LinkOrder.Pong
            words == listOf("wake") -> LinkOrder.Wake
            words == listOf("rest") -> LinkOrder.Rest
            words.size == 3 && words[0] == "open" && STREAM.matches(words[1]) ->
                words[2].toIntOrNull()?.takeIf(::allowsPort)?.let { LinkOrder.Open(words[1], it) }
            else -> null
        }
    }

    /** `relay.signature`: the shared key itself never signs anything. */
    fun signature(secret: String, path: String, stamp: String, nonce: String): String {
        val key = hmac(secret.toByteArray(), "phone-link v1".toByteArray())
        return hmac(key, "$path\n$stamp\n$nonce".toByteArray()).joinToString("") { "%02x".format(it) }
    }

    /**
     * One dial-in. Without a [secret] the PC refuses it, but [why] (what
     * is wrong with the key) reaches the PC's log: a phone that stays silent
     * looks like a phone that is off. [more] is one header of the caller.
     */
    fun request(
        host: String,
        path: String,
        secret: String?,
        stamp: String,
        nonce: String,
        app: Int = 0,
        why: String = "",
        more: String = "",
    ): String = listOfNotNull(
        "GET $path HTTP/1.1",
        "Host: $host",
        "Connection: Upgrade",
        "Upgrade: phone-link",
        "X-Stamp: $stamp",
        "X-Nonce: $nonce",
        "X-App: $app",
        more.takeIf { it.isNotEmpty() },
        "X-Why: ${why.replace(UNPRINTABLE, " ").take(200)}".takeIf { why.isNotEmpty() },
        secret?.let { "X-Sign: ${signature(it, path, stamp, nonce)}" },
    ).joinToString("\r\n", postfix = "\r\n\r\n")

    /**
     * Seconds to wait before the next dial after [misses] in a row: none after
     * a line that worked, at most five minutes, but five seconds while
     * somebody's adb command [waits] for the line.
     */
    fun backoffS(misses: Int, waits: Boolean = false): Long {
        val wait = BACKOFF_S.getOrElse(misses) { minOf(300L, 10L shl (misses - BACKOFF_S.size + 1).coerceAtMost(5)) }
        return if (waits) minOf(wait, 5L) else wait
    }

    /** The bytes of a stream that the PC had when it answered with these headers. */
    fun got(answer: String): Long? = answer.lineSequence()
        .firstOrNull { it.startsWith("X-Got: ") }?.substringAfter(": ")?.trim()?.toLongOrNull()

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key, "HmacSHA256"))
            doFinal(data)
        }
}
