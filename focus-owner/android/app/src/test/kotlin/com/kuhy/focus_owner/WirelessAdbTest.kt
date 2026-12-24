package com.kuhy.focus_owner

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

class WirelessAdbTest {
    private val loopback = InetAddress.getLoopbackAddress()

    @Test
    fun `a port with a listener answers`() {
        ServerSocket(0, 1, loopback).use { assertTrue(answers(it.localPort)) }
    }

    @Test
    fun `a port with no listener does not answer`() {
        val port = ServerSocket(0, 1, loopback).use { it.localPort }
        assertFalse(answers(port))
    }

    @Test
    fun `a socket that connects to itself is not an answer`() {
        val socket = Socket().apply { bind(InetSocketAddress(loopback, 0)) }
        assertFalse(answers(socket.localPort, socket))
    }
}
