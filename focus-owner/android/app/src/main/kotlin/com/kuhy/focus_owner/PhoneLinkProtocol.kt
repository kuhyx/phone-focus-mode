package com.kuhy.focus_owner

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import org.json.JSONObject

/** What the PC may ask over the control connection. */
internal sealed interface LinkOrder {
    /** Answer, so both ends know the line still works. */
    data object Ping : LinkOrder

    /** Dial in again as [stream] and join it to the phone's own loopback [port]. */
    data class Open(val stream: String, val port: Int) : LinkOrder

    /** Switch wireless debugging on and say which ports answer, or `away`: adb is off after a reboot. */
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

    /** Where Android puts wireless debugging; the port changes at each start. */
    val WIRELESS_PORTS = 30_000..50_000

    private const val PASSPHRASE_KEY = "crdt_sync_e2e_passphrase"
    private val STREAM = Regex("[0-9]{1,18}")
    private val UNPRINTABLE = Regex("[^ -~]+")

    /** Only adb's own ports: the link must not open the rest of the phone. */
    fun allowsPort(port: Int): Boolean = port == ADB_PORT || port in WIRELESS_PORTS

    /** One line from the PC, or null for anything unknown or not allowed. */
    fun parse(line: String): LinkOrder? {
        val words = line.trim().split(" ")
        return when {
            words == listOf("ping") -> LinkOrder.Ping
            words == listOf("wake") -> LinkOrder.Wake
            words == listOf("rest") -> LinkOrder.Rest
            words.size == 3 && words[0] == "open" && STREAM.matches(words[1]) ->
                words[2].toIntOrNull()?.takeIf(::allowsPort)?.let { LinkOrder.Open(words[1], it) }
            else -> null
        }
    }

    /** The shared sync passphrase from the login file's text; null while signed out. */
    fun passphrase(loginJson: String): String? = runCatching {
        JSONObject(loginJson).getJSONObject("entries").getString(PASSPHRASE_KEY).trim()
    }.getOrNull()?.takeIf { it.isNotEmpty() }

    /** `relay.signature`: the key is derived, so the passphrase itself never signs anything. */
    fun signature(passphrase: String, path: String, stamp: String, nonce: String): String {
        val key = hmac(passphrase.toByteArray(), "phone-link v1".toByteArray())
        return hmac(key, "$path\n$stamp\n$nonce".toByteArray()).joinToString("") { "%02x".format(it) }
    }

    /**
     * One dial-in. Without a [passphrase] the PC refuses it, but [why] (what
     * is wrong with the login) reaches the PC's log: a phone that stays silent
     * looks like a phone that is off.
     */
    fun request(
        host: String,
        path: String,
        passphrase: String?,
        stamp: String,
        nonce: String,
        app: Int = 0,
        why: String = "",
    ): String = listOfNotNull(
        "GET $path HTTP/1.1",
        "Host: $host",
        "Connection: Upgrade",
        "Upgrade: phone-link",
        "X-Stamp: $stamp",
        "X-Nonce: $nonce",
        "X-App: $app",
        "X-Why: ${why.replace(UNPRINTABLE, " ").take(200)}".takeIf { why.isNotEmpty() },
        passphrase?.let { "X-Sign: ${signature(it, path, stamp, nonce)}" },
    ).joinToString("\r\n", postfix = "\r\n\r\n")

    /** Seconds to wait before dial [failures] + 1: quick at first, at most five minutes. */
    fun backoffS(failures: Int): Long = minOf(300L, 5L shl failures.coerceIn(0, 6))

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key, "HmacSHA256"))
            doFinal(data)
        }
}
