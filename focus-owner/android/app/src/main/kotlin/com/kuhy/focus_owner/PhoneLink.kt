package com.kuhy.focus_owner

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Lets kuhy's PC reach this phone's adb with no cable and no VPN, on any
 * network: the phone dials out to the PC's HTTPS address and keeps one control
 * connection there. For each adb connection the PC asks for, the phone dials
 * in once more and joins that call to its own adbd on loopback. The PC's half
 * is `phone_link/relay.py`; adb still checks the PC's own key.
 *
 * Runs inside [HomeWatchService], whose foreground service keeps the process
 * alive. Android closes a socket when its network goes, so a read error is the
 * signal to dial again; [tick] covers a line that died without one.
 */
internal class PhoneLink(private val context: Context) {
    private val workers = Executors.newCachedThreadPool()
    private val nudges = LinkedBlockingQueue<Unit>(1)
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val awake = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "focus_owner:phone-link")
        .apply { setReferenceCounted(false) }

    @Volatile private var running = true
    @Volatile private var control: Socket? = null
    @Volatile private var heardMs = 0L

    /** When the usual network was last tried while the line runs on mobile data; null when it does not. */
    @Volatile private var fallbackMs: Long? = null

    /** The password from [KeystoreLogin], when it was last asked, and what the PC should know about it. */
    @Volatile private var kept: String? = null
    @Volatile private var refused = false
    private var askedMs: Long? = null

    @Volatile private var why = ""

    private val app = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode.toInt()
    }.getOrDefault(0)

    private val networks = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            nudges.offer(Unit)
        }
    }

    fun start() {
        runCatching { connectivity.registerDefaultNetworkCallback(networks) }
        workers.execute(::keepLinked)
    }

    fun stop() {
        running = false
        runCatching { connectivity.unregisterNetworkCallback(networks) }
        runCatching { control?.close() }
        nudges.offer(Unit)
        workers.shutdown()
    }

    /** From the minute alarm: a silent line is closed, a waiting dial starts now. */
    fun tick() {
        val line = control
        if (line == null) {
            nudges.offer(Unit)
        } else if (SystemClock.elapsedRealtime() - heardMs > SILENT_MS) {
            workers.execute { runCatching { line.close() } }
        } else {
            workers.execute { leaveMobile(line) }
        }
    }

    /** Back from the mobile-data detour once the usual network reaches the PC, but not mid-transfer. */
    private fun leaveMobile(line: Socket) {
        val now = SystemClock.elapsedRealtime()
        if (now - (fallbackMs ?: return) < FALLBACK_MS || awake.isHeld) return
        fallbackMs = now
        if (runCatching { connect(null).close() }.isSuccess) runCatching { line.close() }
    }

    private fun keepLinked() {
        var failures = 0
        while (running) {
            // Every second dial after a miss tries mobile data: some Wi-Fi blocks the PC's
            // address. 1 is the plain redial after a dropped line.
            val held = if (failures > 0 && failures % 2 == 0) mobile() else null
            try {
                hold(held?.first) { failures = 0 }
            } catch (e: Exception) {
                Log.i(TAG, "phone link: ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                held?.second?.let { runCatching { connectivity.unregisterNetworkCallback(it) } }
            }
            if (running) nudges.poll(PhoneLinkProtocol.backoffS(failures++), TimeUnit.SECONDS)
        }
    }

    private fun hold(network: Network?, linked: () -> Unit) = dial("/link", network).use { line ->
        line.soTimeout = 0
        control = line
        heardMs = SystemClock.elapsedRealtime()
        fallbackMs = if (network == null) null else heardMs
        linked()
        Log.i(TAG, "phone link: up${if (network == null) "" else " over mobile data"}")
        try {
            val out = line.outputStream
            for (text in line.inputStream.bufferedReader().lineSequence()) {
                heardMs = SystemClock.elapsedRealtime()
                when (val order = PhoneLinkProtocol.parse(text)) {
                    LinkOrder.Ping -> out.write("pong\n".toByteArray())
                    LinkOrder.Wake -> out.write("${wirelessAnswer()}\n".toByteArray())
                    LinkOrder.Rest -> wireless(false)
                    is LinkOrder.Open -> workers.execute { join(order, network) }
                    null -> Log.w(TAG, "phone link: order refused")
                }
            }
        } finally {
            control = null
        }
    }

    private fun join(order: LinkOrder.Open, network: Network?) {
        awake.acquire(TRAFFIC_WAKE_MS)
        try {
            dial("/stream/${order.stream}", network).use { far ->
                Socket(InetAddress.getLoopbackAddress(), order.port).use { near ->
                    far.soTimeout = 0
                    val back = workers.submit { pump(near, far) }
                    pump(far, near)
                    back.get()
                }
            }
        } catch (e: Exception) {
            Log.i(TAG, "phone link: stream ended: ${e.message}")
        }
    }

    /**
     * One direction until it ends; closing both ends the other direction too.
     * Only traffic keeps the phone awake: adb's connection stays open all day.
     */
    private fun pump(from: Socket, to: Socket) {
        val buffer = ByteArray(BUFFER)
        var awakeMs = 0L
        try {
            val out = to.getOutputStream()
            while (true) {
                val count = from.getInputStream().read(buffer)
                if (count < 0) break
                val now = SystemClock.elapsedRealtime()
                if (now - awakeMs > TRAFFIC_WAKE_MS / 2) {
                    awake.acquire(TRAFFIC_WAKE_MS)
                    awakeMs = now
                }
                out.write(buffer, 0, count)
            }
        } catch (_: IOException) {
            // The other direction closed it.
        } finally {
            runCatching { from.close() }
            runCatching { to.close() }
        }
    }

    /**
     * The sync password: from the login file that kuhy's apps share or, when
     * Android hides that file (no All files access), from this app's own login.
     */
    @Synchronized
    private fun secret(): String? {
        try {
            PhoneLinkProtocol.passphrase(LOGIN.readText())?.let {
                why = ""
                return it
            }
            why = "no sync password in the login file"
        } catch (e: IOException) {
            why = "${e.message}"
        }
        val now = SystemClock.elapsedRealtime()
        if ((kept == null || refused) && askedMs.let { it == null || now - it > KEYSTORE_MS }) {
            askedMs = now
            refused = false
            kept = KeystoreLogin.read(context)
        }
        why += if (kept == null) "; Focuser has no password" else "; this is Focuser's own password"
        return kept
    }

    private fun dial(path: String, network: Network?): SSLSocket {
        val secret = secret()
        val tls = connect(network)
        try {
            val nonce = ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
            val stamp = (System.currentTimeMillis() / 1000).toString()
            tls.outputStream.write(PhoneLinkProtocol.request(HOST, path, secret, stamp, nonce, app, why).toByteArray())
            val answer = head(tls.inputStream)
            if (!answer.startsWith("HTTP/1.1 101 ")) {
                refused = true
                throw IOException("${answer.lineSequence().first()} $why")
            }
            return tls
        } catch (e: Exception) {
            runCatching { tls.close() }
            throw e
        }
    }

    /** A checked TLS connection to the PC, over [network] or the usual one. */
    private fun connect(network: Network?): SSLSocket {
        val plain = Socket()
        try {
            if (network != null) {
                // This app owns the DNS filter VPN, so it may step around it.
                VpnService().protect(plain)
                network.bindSocket(plain)
            }
            val address = network?.getByName(HOST) ?: InetAddress.getByName(HOST)
            plain.connect(InetSocketAddress(address, 443), ANSWER_MS)
            val tls = (SSLSocketFactory.getDefault() as SSLSocketFactory)
                .createSocket(plain, HOST, 443, true) as SSLSocket
            tls.sslParameters = tls.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
            tls.soTimeout = ANSWER_MS
            tls.startHandshake()
            return tls
        } catch (e: Exception) {
            runCatching { plain.close() }
            throw e
        }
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

    private fun mobile(): Pair<Network, ConnectivityManager.NetworkCallback>? {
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

    /**
     * After a reboot adb is off; the PC gets it back through wireless debugging.
     * Only at home: Android asks kuhy to allow it on each Wi-Fi it does not know.
     */
    private fun wirelessAnswer(): String =
        if (HomeWifi.isOnHomeWifi(context)) wirelessPorts().joinToString(" ", "ports ") else "away"

    private fun wirelessPorts(): List<Int> {
        if (!wireless(true)) return emptyList()
        Thread.sleep(WIRELESS_START_MS)
        val scan = Executors.newFixedThreadPool(SCANNERS)
        try {
            return PhoneLinkProtocol.WIRELESS_PORTS
                .map { port -> scan.submit(Callable { port.takeIf(::answers) }) }
                .mapNotNull { it.get() }
        } finally {
            scan.shutdown()
        }
    }

    private fun answers(port: Int): Boolean = runCatching {
        Socket().use { it.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 200) }
    }.isSuccess

    private fun wireless(on: Boolean): Boolean = runCatching {
        context.getSystemService(DevicePolicyManager::class.java).setGlobalSetting(
            ComponentName(context, FocusDeviceAdminReceiver::class.java),
            "adb_wifi_enabled",
            if (on) "1" else "0",
        )
    }.onFailure { Log.w(TAG, "phone link: wireless debugging refused", it) }.isSuccess

    private companion object {
        const val TAG = FocusDeviceAdminReceiver.TAG
        const val HOST = "phone.kuhy.duckdns.org"
        const val ANSWER_MS = 15_000
        const val BUFFER = 65_536
        const val MAX_HEAD = 8_192
        const val SCANNERS = 32
        const val WIRELESS_START_MS = 3_000L

        /** Two missed pings of relay.py (PING_S = 240) and some slack. */
        const val SILENT_MS = 500_000L

        /** How often a line on mobile data checks whether the usual network works again. */
        const val FALLBACK_MS = 300_000L

        /** How often a phone whose own login is missing or refused starts an engine to read it again. */
        const val KEYSTORE_MS = 300_000L

        /** How long the phone stays awake after adb traffic. */
        const val TRAFFIC_WAKE_MS = 30_000L
        val LOGIN = File("/sdcard/kuhy-sync/login.json")
    }
}
