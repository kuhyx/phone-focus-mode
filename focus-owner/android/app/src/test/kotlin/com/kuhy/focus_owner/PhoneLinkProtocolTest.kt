package com.kuhy.focus_owner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneLinkProtocolTest {
    @Test
    fun `signs exactly like the PC`() {
        // The same vector is in tests/test_phone_link.py.
        assertEquals(
            "052f5c57d2c3f422bbe1174c4d9a10f4b968ea831c347d4fc74dc9f05ffe92b2",
            PhoneLinkProtocol.signature("pw", "/link", "1700000000", "ab"),
        )
    }

    @Test
    fun `reads the PC's orders`() {
        assertEquals(LinkOrder.Ping, PhoneLinkProtocol.parse("ping"))
        assertEquals(LinkOrder.Wake, PhoneLinkProtocol.parse("wake"))
        assertEquals(LinkOrder.Rest, PhoneLinkProtocol.parse("rest"))
        assertEquals(LinkOrder.Open("7", 5555), PhoneLinkProtocol.parse("open 7 5555"))
        assertEquals(LinkOrder.Open("8", 43815), PhoneLinkProtocol.parse("open 8 43815"))
    }

    @Test
    fun `opens nothing but adb's own ports`() {
        for (line in listOf("open 7 22", "open 7 8080", "open ../x 5555", "open 7", "open 7 x", "", "reboot")) {
            assertNull(line, PhoneLinkProtocol.parse(line))
        }
    }

    @Test
    fun `reads the passphrase from the login file, null while signed out`() {
        assertEquals("s3", PhoneLinkProtocol.passphrase("""{"version":1,"entries":{"crdt_sync_e2e_passphrase":"s3\n"}}"""))
        assertNull(PhoneLinkProtocol.passphrase("""{"version":1,"entries":{}}"""))
        assertNull(PhoneLinkProtocol.passphrase("not json"))
    }

    @Test
    fun `the request ends its headers and never holds the passphrase`() {
        val request = PhoneLinkProtocol.request("h", "/link", "secret-pass", "1", "n")
        assertTrue(request.startsWith("GET /link HTTP/1.1\r\nHost: h\r\n"))
        assertTrue(request.endsWith("\r\n\r\n"))
        assertTrue(!request.contains("secret-pass"))
    }

    @Test
    fun `without a passphrase the request says why, on one line, unsigned`() {
        val request = PhoneLinkProtocol.request("h", "/link", null, "1", "n", 313, "no\r\nX-Sign: file")
        assertTrue(request.endsWith("X-App: 313\r\nX-Why: no X-Sign: file\r\n\r\n"))
    }

    @Test
    fun `a signed request says too that the login file did not do`() {
        val request = PhoneLinkProtocol.request("h", "/link", "secret-pass", "1", "n", 313, "no file")
        assertTrue(request.contains("X-Why: no file\r\nX-Sign: "))
    }

    @Test
    fun `waits longer after each miss, five minutes at most`() {
        assertEquals(listOf(5L, 10L, 20L), (0..2).map(PhoneLinkProtocol::backoffS))
        assertEquals(300L, PhoneLinkProtocol.backoffS(40))
    }
}
