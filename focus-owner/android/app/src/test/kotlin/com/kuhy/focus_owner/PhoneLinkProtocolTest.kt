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
        assertEquals(LinkOrder.Pong, PhoneLinkProtocol.parse("pong"))
        assertEquals(LinkOrder.Wake, PhoneLinkProtocol.parse("wake"))
        assertEquals(LinkOrder.Rest, PhoneLinkProtocol.parse("rest"))
        assertEquals(LinkOrder.Open("7", 5555), PhoneLinkProtocol.parse("open 7 5555"))
        assertEquals(LinkOrder.Open("8", 43815), PhoneLinkProtocol.parse("open 8 43815"))
        // The numbers are in phone_test.py too.
        assertEquals(LinkOrder.Open("9", 8148), PhoneLinkProtocol.parse("open 9 8148"))
        assertEquals(LinkOrder.Open("9", 8149), PhoneLinkProtocol.parse("open 9 8149"))
    }

    @Test
    fun `opens nothing but adb's own ports`() {
        for (line in listOf("open 7 22", "open 7 8080", "open ../x 5555", "open 7", "open 7 x", "", "reboot")) {
            assertNull(line, PhoneLinkProtocol.parse(line))
        }
    }

    @Test
    fun `the request ends its headers and never holds the key`() {
        val request = PhoneLinkProtocol.request("h", "/link", "secret-pass", "1", "n")
        assertTrue(request.startsWith("GET /link HTTP/1.1\r\nHost: h\r\n"))
        assertTrue(request.endsWith("\r\n\r\n"))
        assertTrue(!request.contains("secret-pass"))
    }

    @Test
    fun `without a key the request says why, on one line, unsigned`() {
        val request = PhoneLinkProtocol.request("h", "/link", null, "1", "n", 313, "no\r\nX-Sign: file")
        assertTrue(request.endsWith("X-App: 313\r\nX-Why: no X-Sign: file\r\n\r\n"))
    }

    @Test
    fun `a signed request says too what the app noted`() {
        val request = PhoneLinkProtocol.request("h", "/link", "secret-pass", "1", "n", 313, "no file")
        assertTrue(request.contains("X-Why: no file\r\nX-Sign: "))
    }

    @Test
    fun `dials at once after a good line, then waits longer after each miss, five minutes at most`() {
        assertEquals(listOf(0L, 1L, 2L, 5L, 10L, 20L, 40L), (0..6).map { PhoneLinkProtocol.backoffS(it) })
        assertEquals(300L, PhoneLinkProtocol.backoffS(40))
    }

    @Test
    fun `waits five seconds at most while an adb command waits`() {
        assertEquals(listOf(0L, 1L, 2L, 5L, 5L, 5L), (0..5).map { PhoneLinkProtocol.backoffS(it, waits = true) })
    }

    @Test
    fun `reads how much the PC has got`() {
        assertEquals(17L, PhoneLinkProtocol.got("HTTP/1.1 101 x\r\nUpgrade: phone-link\r\nX-Got: 17\r\n\r\n"))
        assertNull(PhoneLinkProtocol.got("HTTP/1.1 101 x\r\n\r\n"))
    }
}
