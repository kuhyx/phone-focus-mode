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

    data object Shot : TestOrder

    data object Tree : TestOrder

    data class Tap(val x: Int, val y: Int) : TestOrder

    data class Swipe(val x: Int, val y: Int, val toX: Int, val toY: Int) : TestOrder

    data class Key(val name: String) : TestOrder

    data class Type(val text: String) : TestOrder

    /** One order for [app] on its own hidden screen, passed on as it is: see [PhoneTestHidden]. */
    data class Hidden(val app: String, val word: String, val rest: String) : TestOrder
}

/**
 * The pure half of [PhoneTest], for the time after a restart when Android keeps adb shut on mobile data.
 * adb checks the PC's own key, so this does too: the link key alone must not steer the phone.
 */
internal object PhoneTestProtocol {
    val KEYS = setOf("back", "home", "recents", "notifications")

    /** What a test may see and touch: kuhy's own apps, what they open and the home screen. Never his bank or his chats. */
    private val AROUND = setOf(
        "com.android.systemui",
        "com.google.android.permissioncontroller",
        "com.android.permissioncontroller",
    )
    private const val FAR = 5_000

    /** How many numbers each order for the hidden screen takes; `type` takes text. */
    private val HIDDEN = mapOf("start" to 0, "stop" to 0, "shot" to 0, "back" to 0, "tap" to 2, "swipe" to 4)
    private const val CRASH_LINE = "========================================"
    private val APP = Regex("com\\.kuhy(\\.[a-z][a-z0-9_]*)+")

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

    fun mayShow(app: String, home: String?): Boolean = app.matches(APP) || app in AROUND || app == home

    /** One line from the PC, or null for anything unknown or not allowed. */
    fun parse(line: String): TestOrder? {
        if (line.startsWith("type ")) return TestOrder.Type(line.removePrefix("type "))
        if (line.startsWith("hidden ")) return hidden(line.removePrefix("hidden "))
        val words = line.trim().split(" ")
        val spots = words.drop(1).mapNotNull { word -> word.toIntOrNull()?.takeIf { it in 0..FAR } }
        val app = words.last().takeIf { it.matches(APP) }
        return when (words[0] to words.size) {
            "shot" to 1 -> TestOrder.Shot
            "tree" to 1 -> TestOrder.Tree
            "info" to 2 -> app?.let(TestOrder::Info)
            "launch" to 2 -> app?.let(TestOrder::Launch)
            "dump" to 3 -> app?.let { dump(words[1], it) }
            "key" to 2 -> words[1].takeIf { it in KEYS }?.let(TestOrder::Key)
            "tap" to 3 -> spots.takeIf { it.size == 2 }?.let { (x, y) -> TestOrder.Tap(x, y) }
            "swipe" to 5 -> spots.takeIf { it.size == 4 }?.let { (x, y, toX, toY) -> TestOrder.Swipe(x, y, toX, toY) }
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
        "crashes" -> TestOrder.Dump(listOf("dropbox", "--print", "data_app_crash"), app)
        else -> null
    }

    /** The crash reports in [dropbox] that are [app]'s own. */
    fun crashesOf(app: String, dropbox: String): String = dropbox.split(CRASH_LINE)
        .filter { report -> report.lineSequence().any { it.trim() == "Process: $app" } }
        .joinToString("\n") { it.trim() }
        .ifEmpty { "no crash of $app" }
}
