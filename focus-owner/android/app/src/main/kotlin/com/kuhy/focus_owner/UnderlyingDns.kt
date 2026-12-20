package com.kuhy.focus_owner

import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap

/**
 * The DNS servers of the networks underneath the VPN, and a way to ask them.
 *
 * Nothing is configured or hardcoded: the servers are the ones Android got
 * for the Wi-Fi or mobile network from DHCP / the carrier, i.e. what the phone
 * uses with nothing installed. Each query goes out on a socket bound to that
 * [Network] (and protect()ed by [protect]), so it never re-enters the tunnel.
 */
internal class UnderlyingDns(
    private val cm: ConnectivityManager,
    private val protect: (DatagramSocket) -> Boolean,
) : DnsUpstream {
    private class Entry(
        val network: Network,
        var servers: List<InetAddress> = emptyList(),
        var validated: Boolean = false,
        var wifiLike: Boolean = false,
    )

    private val entries = ConcurrentHashMap<Network, Entry>()

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            entries.putIfAbsent(network, Entry(network))
        }

        override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) {
            entries.getOrPut(network) { Entry(network) }.servers = lp.dnsServers
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            val e = entries.getOrPut(network) { Entry(network) }
            e.validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            e.wifiLike = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        }

        override fun onLost(network: Network) {
            entries.remove(network)
        }
    }

    fun start() {
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        cm.registerNetworkCallback(request, callback)
    }

    fun stop() {
        runCatching { cm.unregisterNetworkCallback(callback) }
    }

    /** Networks with DNS servers, the one Android would use by default first. */
    private fun ranked(): List<Entry> = entries.values
        .filter { it.servers.isNotEmpty() }
        .sortedWith(compareByDescending<Entry> { it.validated }.thenByDescending { it.wifiLike })

    override fun forward(query: ByteArray): ByteArray? {
        val deadline = System.nanoTime() + TOTAL_BUDGET_MS * NANOS_PER_MS
        for (entry in ranked()) {
            // IPv4 servers first: the usual router address, no scope-id quirks.
            val servers = entry.servers.sortedBy { it is java.net.Inet6Address }
            for (server in servers) {
                if (System.nanoTime() >= deadline) return null
                ask(entry.network, server, query)?.let { return it }
            }
        }
        return null
    }

    private fun ask(network: Network, server: InetAddress, query: ByteArray): ByteArray? = try {
        DatagramSocket().use { socket -> exchange(socket, network, server, query) }
    } catch (_: SocketTimeoutException) {
        null
    } catch (e: java.io.IOException) {
        Log.d(TAG, "dns ask $server failed: ${e.message}")
        null
    }

    private fun exchange(socket: DatagramSocket, network: Network, server: InetAddress, query: ByteArray): ByteArray {
        protect(socket)
        network.bindSocket(socket)
        socket.soTimeout = ATTEMPT_TIMEOUT_MS
        socket.send(DatagramPacket(query, query.size, server, DNS_PORT))
        val buf = ByteArray(MAX_REPLY)
        while (true) {
            val packet = DatagramPacket(buf, buf.size)
            socket.receive(packet)
            // Only the answer to this very query counts.
            if (packet.length >= 2 && buf[0] == query[0] && buf[1] == query[1]) {
                return buf.copyOf(packet.length)
            }
        }
    }

    private companion object {
        const val TAG = "FocusDns"
        const val DNS_PORT = 53
        const val ATTEMPT_TIMEOUT_MS = 2_000
        const val TOTAL_BUDGET_MS = 5_000L
        const val NANOS_PER_MS = 1_000_000L
        const val MAX_REPLY = 4_096
    }
}
