package com.kuhy.focus_owner

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import android.util.Log
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** Makes [PhoneLink]'s connections to the PC: finds it, checks its certificate and signs each dial-in. */
internal class PhoneLinkDialer(private val context: Context, private val workers: Executor) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    /** Sockets that are still being connected, and since when. */
    private val dialing = ConcurrentHashMap<Socket, Long>()
    @Volatile private var address: InetAddress? = null

    /** The link's key, when it was last asked for, and whether the PC refused it. */
    @Volatile private var found: LinkKey? = null
    @Volatile private var refused = false
    private var askedMs = 0L

    private val app = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode.toInt()
    }.getOrDefault(0)

    /** One connection to the PC. */
    inner class Line(val plain: Socket, val tls: SSLSocket, val network: Network?) : LinkLine {
        override var got = 0L
        override val input: InputStream get() = tls.inputStream
        override val output: OutputStream get() = tls.outputStream

        /** The plain socket first: closing TLS waits for a write that hangs. */
        override fun cut() {
            runCatching { plain.close() }
            runCatching { workers.execute { runCatching { tls.close() } } }
        }

        fun say(text: String) = synchronized(this) { output.write("$text\n".toByteArray()) }
    }

    /** Gives up the dials that started before [oldMs]: they hang on a network that is gone. */
    fun dropOlderThan(oldMs: Long) {
        for ((socket, sinceMs) in dialing) if (sinceMs < oldMs) runCatching { socket.close() }
    }

    /** One signed dial-in to [path]; throws unless the PC takes it. */
    fun dial(path: String, network: Network?, more: String): Line {
        val link = key()
        val line = connect(network)
        try {
            val stamp = (System.currentTimeMillis() / 1000).toString()
            val request = PhoneLinkProtocol.request(HOST, path, link.key, stamp, nonce(), app, link.reason, more)
            line.output.write(request.toByteArray())
            val answer = head(line.input)
            if (answer.startsWith("HTTP/1.1 410 ")) throw LinkOver()
            if (!answer.startsWith("HTTP/1.1 101 ")) {
                refused = refused || answer.startsWith("HTTP/1.1 404 ")
                throw IOException("${answer.lineSequence().first()} ${link.reason}")
            }
            line.got = PhoneLinkProtocol.got(answer) ?: 0
            line.tls.soTimeout = 0
            return line
        } catch (e: Exception) {
            line.cut()
            throw e
        }
    }

    /** A checked TLS connection to the PC, over [network] or the usual one. */
    fun connect(network: Network?): Line {
        val plain = Socket()
        dialing[plain] = SystemClock.elapsedRealtime()
        try {
            if (network != null) {
                // This app owns the DNS filter VPN, so it may step around it.
                VpnService().protect(plain)
                network.bindSocket(plain)
            }
            plain.connect(InetSocketAddress(find(network), 443), ANSWER_MS)
            plain.tcpNoDelay = true
            val tls = (SSLSocketFactory.getDefault() as SSLSocketFactory)
                .createSocket(plain, HOST, 443, true) as SSLSocket
            tls.sslParameters = tls.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
            tls.soTimeout = ANSWER_MS
            tls.startHandshake()
            return Line(plain, tls, network)
        } catch (e: Exception) {
            runCatching { plain.close() }
            throw e
        } finally {
            dialing.remove(plain)
        }
    }

    /** The PC's address; the last one that was found when a poor network loses the question. */
    private fun find(network: Network?): InetAddress = try {
        (network?.getByName(HOST) ?: InetAddress.getByName(HOST)).also { address = it }
    } catch (e: IOException) {
        address ?: throw e
    }

    /** Byte by byte: what follows the headers already belongs to the stream. */
    private fun head(input: InputStream): String {
        val text = StringBuilder()
        while (!text.endsWith("\r\n\r\n") && text.length < MAX_HEAD) {
            val byte = input.read()
            if (byte < 0) break
            text.append(byte.toChar())
        }
        return text.toString()
    }

    /** Mobile data, kept on until the callback is unregistered; null when there is none. */
    fun mobile(): Pair<Network, ConnectivityManager.NetworkCallback>? {
        val found = LinkedBlockingQueue<Network>(1)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                found.offer(network)
            }
        }
        val wanted = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        return runCatching {
            connectivity.requestNetwork(wanted, callback)
            val network = found.poll(ANSWER_MS.toLong(), TimeUnit.MILLISECONDS)
            if (network == null) connectivity.unregisterNetworkCallback(callback)
            network?.let { it to callback }
        }.getOrNull()
    }

    /** The kernel finds a dead control line within two minutes, without waking this app. */
    fun keepAlive(plain: Socket) = runCatching<Unit> {
        plain.keepAlive = true
        ParcelFileDescriptor.fromSocket(plain).use {
            val options = mapOf(TCP_KEEPIDLE to 60, TCP_KEEPINTVL to 10, TCP_KEEPCNT to 4)
            for ((option, value) in options) {
                Os.setsockoptInt(it.fileDescriptor, OsConstants.IPPROTO_TCP, option, value)
            }
        }
    }.onFailure { Log.w(TAG, "phone link: no keepalive", it) }

    /** The key from the last look, or from a new one when that is old and did not do. */
    @Synchronized
    private fun key(): LinkKey {
        val now = SystemClock.elapsedRealtime()
        found?.let { if (now - askedMs < KEY_MS || (it.key != null && !refused)) return it }
        askedMs = now
        refused = false
        return LinkKey.read(context).also { found = it }
    }

    fun nonce() = ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }

    private companion object {
        const val TAG = FocusDeviceAdminReceiver.TAG
        const val HOST = "phone.kuhy.duckdns.org"
        const val ANSWER_MS = 15_000
        const val MAX_HEAD = 8_192

        /** From linux/tcp.h; OsConstants lacks them. */
        const val TCP_KEEPIDLE = 4
        const val TCP_KEEPINTVL = 5
        const val TCP_KEEPCNT = 6

        /** How often a phone whose key is missing or refused starts an engine to look again. */
        const val KEY_MS = 300_000L
    }
}
