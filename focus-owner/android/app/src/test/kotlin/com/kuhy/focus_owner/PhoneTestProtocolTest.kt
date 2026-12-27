package com.kuhy.focus_owner

import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneTestProtocolTest {
    private val pc = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    private fun sign(text: String, key: PrivateKey = pc.private): String =
        Signature.getInstance("SHA256withRSA").run {
            initSign(key)
            update(text.toByteArray())
            Base64.getEncoder().encodeToString(sign())
        }

    @Test
    fun `only the PC's own key opens the channel, and only for this nonce`() {
        val good = sign("phone-test v1\nabc")
        assertTrue(PhoneTestProtocol.proves("abc", good, pc.public))
        assertFalse("an old answer", PhoneTestProtocol.proves("abd", good, pc.public))
        assertFalse("another key", PhoneTestProtocol.proves("abc", good))
        assertFalse("another purpose", PhoneTestProtocol.proves("abc", sign("abc"), pc.public))
        for (junk in listOf("", "!", "AAAA")) assertFalse(junk, PhoneTestProtocol.proves("abc", junk, pc.public))
    }

    @Test
    fun `reads each order`() {
        val orders = mapOf(
            "info com.kuhy.phone" to TestOrder.Info("com.kuhy.phone"),
            "launch com.kuhy.focus_owner" to TestOrder.Launch("com.kuhy.focus_owner"),
            "dump package com.kuhy.phone" to TestOrder.Dump(listOf("package", "com.kuhy.phone")),
            "dump notices com.kuhy.phone" to
                TestOrder.Dump(listOf("notification", "--noredact", "--package", "com.kuhy.phone")),
            "dump exits com.kuhy.phone" to TestOrder.Dump(listOf("activity", "exit-info", "com.kuhy.phone")),
            "dump crashes com.kuhy.phone" to
                TestOrder.Dump(listOf("dropbox", "--print", "data_app_crash"), "com.kuhy.phone"),
            "shot" to TestOrder.Shot,
            "tree" to TestOrder.Tree,
            "tap 10 20" to TestOrder.Tap(10, 20),
            "swipe 1 2 3 4" to TestOrder.Swipe(1, 2, 3, 4),
            "key back" to TestOrder.Key("back"),
            "type two  words" to TestOrder.Type("two  words"),
            "hidden com.kuhy.phone start" to TestOrder.Hidden("com.kuhy.phone", "start", ""),
            "hidden com.kuhy.phone tap 10 20" to TestOrder.Hidden("com.kuhy.phone", "tap", "10 20"),
            "hidden com.kuhy.phone swipe 1 2 3 4" to TestOrder.Hidden("com.kuhy.phone", "swipe", "1 2 3 4"),
            "hidden com.kuhy.phone type two  words" to TestOrder.Hidden("com.kuhy.phone", "type", "two  words"),
        )
        for ((line, order) in orders) assertEquals(line, order, PhoneTestProtocol.parse(line))
    }

    @Test
    fun `refuses other apps, other dumps and broken lines`() {
        val lines = listOf(
            "", "sh id", "info com.bank.app", "launch com.kuhy", "launch com.kuhy.a;id", "launch", "dump notices",
            "dump account com.kuhy.phone", "dump notices com.bank.app", "key power", "tap 1", "tap a b", "tap -1 2",
            "tap 1 9999", "swipe 1 2 3", "swipe 1 2 3 x", "shot now",
            "hidden", "hidden com.kuhy.phone", "hidden com.bank.app start", "hidden com.kuhy.phone start now",
            "hidden com.kuhy.phone tap 1", "hidden com.kuhy.phone tap 1 x", "hidden com.kuhy.phone tap 1 9999",
            "hidden com.kuhy.phone type", "hidden com.kuhy.phone key home",
        )
        for (line in lines) assertNull(line, PhoneTestProtocol.parse(line))
    }

    @Test
    fun `shows kuhy's own apps, what they open and the home screen`() {
        for (app in listOf("com.kuhy.phone", "com.android.systemui", "org.home")) {
            assertTrue(app, PhoneTestProtocol.mayShow(app, "org.home"))
        }
        for (app in listOf("com.whatsapp", "com.android.settings", "com.kuhyx.fake", "")) {
            assertFalse(app, PhoneTestProtocol.mayShow(app, null))
        }
    }

    @Test
    fun `keeps one app's crashes only`() {
        val line = "========================================"
        val dropbox = "Drop box contents: 2 entries\n$line\n2026-12-27 data_app_crash (text, 9 bytes)\n" +
            "Process: com.bank.app\nsecret\n$line\n2026-12-27 data_app_crash (text, 9 bytes)\n" +
            "Process: com.kuhy.phone\njava.lang.Error: x\n"
        val mine = PhoneTestProtocol.crashesOf("com.kuhy.phone", dropbox)
        assertTrue(mine, mine.endsWith("Process: com.kuhy.phone\njava.lang.Error: x"))
        assertFalse(mine, "secret" in mine)
        assertEquals("no crash of com.kuhy.sms", PhoneTestProtocol.crashesOf("com.kuhy.sms", dropbox))
    }
}
