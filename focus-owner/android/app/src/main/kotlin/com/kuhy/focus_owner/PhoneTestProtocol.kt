package com.kuhy.focus_owner

import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/** What the PC may ask while it tests an app without adb. */
internal sealed interface TestOrder {
    data class Info(val app: String) : TestOrder

    data class Launch(val app: String) : TestOrder

    /** One `dumpsys` call; [about] keeps only that app's crashes, because dropbox itself cannot. */
    data class Dump(val args: List<String>, val about: String? = null) : TestOrder

    /** One order for [app] on its own hidden screen, passed on as it is: see [PhoneTestHidden]. */
    data class Hidden(val app: String, val word: String, val rest: String) : TestOrder
}

/**
 * The pure half of [PhoneTest], for the time after a restart when Android keeps adb shut on mobile data.
 * adb checks the PC's own key, so this does too: the link key alone must not steer the phone.
 */
internal object PhoneTestProtocol {
    private const val FAR = 5_000

    /** How many numbers each order for the hidden screen takes; `type` takes text. */
    private val HIDDEN = mapOf("start" to 0, "stop" to 0, "shot" to 0, "back" to 0, "tap" to 2, "swipe" to 4)
    private const val CRASH_LINE = "========================================"
    private val APP = Regex("com\\.kuhy(\\.[a-z][a-z0-9_]*)+")

    /** Unified is his too, but it has no hidden screen. */
    private val READ_ONLY = Regex("(com\\.kuhy|io\\.itch\\.kuhyx)(\\.[a-z][a-z0-9_]*)+")

    /** What the whole phone says about its battery. */
    private val PHONE = mapOf(
        "usage" to listOf("batterystats", "--usage"),
        "history" to listOf("batterystats", "--history"),
        "alarms" to listOf("alarm"),
        "power" to listOf("power"),
    )

    /** The public half of the PC's adb key. */
    const val PC_KEY =
        "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAnirKxGl5mMyQu/7pQOheto5TZows3IIvMnsDYUVfV17DIVlvzP40" +
        "ceb/BcNq8FFkeAlibxAGLASTuVU6ZOvPRRQ40kHpwpNx44pU2PU4F3v4z0vuN5+lAHc9L3nQwCTojssAjg2+XM6xb0HfsYQ1" +
        "HO44MUCH0/CUqKkLdopgoHYRoOZbD6wevzauYHRfALGeoLhE3OnFVr+EKUaPZTSXVYZ0UDNGyj3BiTC48ERp8hq9hY4qVB02" +
        "jvhwlXgSesN5yNTGD9pYjBdPLuz7a6JQKwKBF9S4ySopXdo6dZkLb6x9Z+AMQImLqDmhZO1s/2jvW/BDirJJrFii6ihLGmQG" +
        "kwIDAQAB"

    fun publicKey(base64: String = PC_KEY): PublicKey =
        KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(base64)))

    /** Whether [signature] is the PC's own answer to this one [nonce]. */
    fun proves(nonce: String, signature: String, key: PublicKey = publicKey()): Boolean = runCatching {
        Signature.getInstance("SHA256withRSA").run {
            initVerify(key)
            update("phone-test v1\n$nonce".toByteArray())
            verify(Base64.getDecoder().decode(signature))
        }
    }.getOrDefault(false)

    /** One line from the PC, or null for anything unknown or not allowed. */
    fun parse(line: String): TestOrder? {
        if (line.startsWith("hidden ")) return hidden(line.removePrefix("hidden "))
        val words = line.trim().split(" ")
        val app = words.last().takeIf { it.matches(APP) }
        val read = words.last().takeIf { it.matches(READ_ONLY) }
        return when (words[0] to words.size) {
            "info" to 2 -> read?.let(TestOrder::Info)
            "launch" to 2 -> app?.let(TestOrder::Launch)
            "dump" to 2 -> PHONE[words[1]]?.let { TestOrder.Dump(it) }
            "dump" to 3 -> read?.let { dump(words[1], it) }
            else -> null
        }
    }

    private fun hidden(line: String): TestOrder.Hidden? {
        val words = line.split(" ", limit = 3)
        val order = TestOrder.Hidden(words[0], words.getOrElse(1) { "" }, words.getOrElse(2) { "" })
        val numbers = if (order.rest.isEmpty()) emptyList() else order.rest.split(" ").map { it.toIntOrNull() ?: -1 }
        val fits = if (order.word == "type") {
            order.rest.isNotEmpty()
        } else {
            numbers.size == HIDDEN[order.word] && numbers.all { it in 0..FAR }
        }
        return order.takeIf { fits && order.app.matches(APP) }
    }

    private fun dump(what: String, app: String): TestOrder.Dump? = when (what) {
        "package" -> TestOrder.Dump(listOf("package", app))
        "notices" -> TestOrder.Dump(listOf("notification", "--noredact", "--package", app))
        "exits" -> TestOrder.Dump(listOf("activity", "exit-info", app))
        "battery" -> TestOrder.Dump(listOf("batterystats", "--charged", app))
        "crashes" -> TestOrder.Dump(listOf("dropbox", "--print", "data_app_crash"), app)
        else -> null
    }

    /** The crash reports in [dropbox] that are [app]'s own. */
    fun crashesOf(app: String, dropbox: String): String = dropbox.split(CRASH_LINE)
        .filter { report -> report.lineSequence().any { it.trim() == "Process: $app" } }
        .joinToString("\n") { it.trim() }
        .ifEmpty { "no crash of $app" }
}
