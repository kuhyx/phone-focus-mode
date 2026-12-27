package com.kuhy.focus_owner

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lets kuhy's PC reach this phone's adb with no cable and no VPN, on any
 * network: the phone dials out to the PC's HTTPS address and keeps one control
 * connection there. For each adb connection the PC asks for, the phone dials
 * in once more and joins that call to its own adbd on loopback. The PC's half
 * is `phone_link/relay.py`; adb still checks the PC's own key.
 *
 * Made for mobile data, where lines break and go silent all the time: an adb
 * connection is a [LinkStream], which moves to a new line and loses nothing.
 * The streams follow the control line, over the same network; only a test that asks for mobile data keeps to that.
 *
 * Runs inside [HomeWatchService], whose foreground service keeps the process
 * alive. Android closes a socket when its network goes, so a read error is the
 * signal to dial again; TCP keepalive, a network change and [tick] cover a line
 * that died without one.
 */
internal class PhoneLink(private val context: Context) {
    private val workers = Executors.newCachedThreadPool()
    private val dialer = PhoneLinkDialer(context, workers)
    private val wireless = WirelessAdb(context)
    private val tests = PhoneTest(context, workers)
    private val nudges = LinkedBlockingQueue<Unit>(1)
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val awake = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "focus_owner:phone-link")
        .apply { setReferenceCounted(false) }

    @Volatile private var running = true
    @Volatile private var control: PhoneLinkDialer.Line? = null
    @Volatile private var heardMs = 0L

    /** The PC drops every call of another run: their streams died with it. */
    private val run = dialer.nonce()
    private val streams = ConcurrentHashMap<String, LinkStream>()
    private val probing = AtomicBoolean()

    /** When the usual network was last tried while the line runs on mobile data; null when it does not. */
    @Volatile private var fallbackMs: Long? = null

    @Volatile private var awakeMs = 0L

    private val networks = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = networkChanged()

        override fun onLost(network: Network) = networkChanged()
    }

    fun start() {
        // Any real network: the default one is this app's own VPN, which stays when the one under it changes.
        val real = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
        runCatching { connectivity.registerNetworkCallback(real, networks) }
        workers.execute(::keepLinked)
    }

    fun stop() {
        running = false
        runCatching { connectivity.unregisterNetworkCallback(networks) }
        control?.cut()
        streams.values.forEach(LinkStream::end)
        nudges.offer(Unit)
        workers.shutdown()
    }

    /** From the minute alarm: a silent line is tested, a waiting dial starts now. */
    fun tick() {
        val line = control
        if (line == null) {
            nudges.offer(Unit)
        } else if (SystemClock.elapsedRealtime() - heardMs > SILENT_MS) {
            probe()
        } else {
            workers.execute { runCatching { leaveMobile(line) } }
        }
    }

    private fun networkChanged() {
        if (!running) return
        nudges.offer(Unit)
        // A younger dial is already on the new network.
        dialer.dropOlderThan(SystemClock.elapsedRealtime() - FRESH_MS)
        probe()
    }

    /** Asks the PC for a sign of life over the control line, and cuts that line when none comes. */
    private fun probe() {
        val line = control ?: return
        if (!running || !probing.compareAndSet(false, true)) return
        workers.execute {
            try {
                awake.acquire(TRAFFIC_WAKE_MS)
                val askedMs = SystemClock.elapsedRealtime()
                line.say("ping")
                while (heardMs < askedMs && control === line) {
                    if (SystemClock.elapsedRealtime() - askedMs > PROBE_MS) {
                        Log.i(TAG, "phone link: the line is silent")
                        line.cut()
                        break
                    }
                    Thread.sleep(PROBE_MS / 40)
                }
            } catch (_: Exception) {
                line.cut()
            } finally {
                probing.set(false)
            }
        }
    }

    /** Back from the mobile-data detour once the usual network reaches the PC; the streams move along. */
    private fun leaveMobile(line: PhoneLinkDialer.Line) {
        val now = SystemClock.elapsedRealtime()
        if (now - (fallbackMs ?: return) < FALLBACK_MS) return
        fallbackMs = now
        if (runCatching { dialer.connect(null).cut() }.isSuccess) line.cut()
    }

    private fun keepLinked() {
        var misses = 0
        while (running) {
            // Every second dial after a miss tries mobile data: some Wi-Fi blocks the PC's address.
            val held = if (misses > 0 && misses % 2 == 0) dialer.mobile() else null
            var upMs: Long? = null
            try {
                hold(held?.first) { upMs = SystemClock.elapsedRealtime() }
            } catch (e: Exception) {
                Log.i(TAG, "phone link: ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                held?.second?.let { runCatching { connectivity.unregisterNetworkCallback(it) } }
            }
            misses = if (SystemClock.elapsedRealtime() - (upMs ?: Long.MAX_VALUE) >= STEADY_MS) 0 else misses + 1
            val waitS = PhoneLinkProtocol.backoffS(misses, streams.isNotEmpty())
            if (running && waitS > 0) nudges.poll(waitS, TimeUnit.SECONDS)
        }
    }

    private fun hold(network: Network?, linked: () -> Unit) {
        val line = dialer.dial("/link", network, "X-Run: $run")
        try {
            dialer.keepAlive(line.plain)
            heardMs = SystemClock.elapsedRealtime()
            fallbackMs = if (network == null) null else heardMs
            linked()
            control = line
            Log.i(TAG, "phone link: up${if (network == null) "" else " over mobile data"}")
            // What broke this line broke theirs too, even if they have not noticed.
            streams.values.forEach(LinkStream::cut)
            for (text in line.input.bufferedReader().lineSequence()) {
                heardMs = SystemClock.elapsedRealtime()
                when (val order = PhoneLinkProtocol.parse(text)) {
                    LinkOrder.Ping -> line.say("pong")
                    LinkOrder.Pong -> Unit
                    // Takes seconds, and the line must still answer.
                    LinkOrder.Wake -> workers.execute { runCatching { line.say(wireless.answer()) } }
                    LinkOrder.Rest -> wireless.switch(false)
                    is LinkOrder.Open -> open(order, line)
                    null -> Log.w(TAG, "phone link: order refused")
                }
            }
        } finally {
            control = null
            line.cut()
        }
    }

    /**
     * Joins a new stream to adbd or to [PhoneTest]; one that is known already is tested, because the PC hears
     * nothing on it.
     */
    private fun open(order: LinkOrder.Open, line: PhoneLinkDialer.Line) {
        val near = Socket()
        var mobile: Pair<Network, ConnectivityManager.NetworkCallback>? = null
        val stream = LinkStream(near, onTraffic = ::stayAwake) { got -> dialStream(order.stream, got, mobile?.first) }
        streams.putIfAbsent(order.stream, stream)?.let { return it.probe() }
        workers.execute {
            try {
                stayAwake()
                if (order.port == PhoneLinkProtocol.MOBILE_TEST_PORT) {
                    mobile = dialer.mobile() ?: return@execute line.say("no-mobile ${order.stream}")
                }
                val port = if (PhoneLinkProtocol.isTest(order.port)) tests.listen() else order.port
                val door = InetSocketAddress(InetAddress.getLoopbackAddress(), port)
                if (runCatching { near.connect(door, ANSWER_MS) }.isSuccess) {
                    stream.run()
                } else {
                    line.say("refused ${order.stream}")
                }
            } catch (e: Exception) {
                Log.i(TAG, "phone link: stream ended: ${e.message}")
            } finally {
                streams.remove(order.stream)
                mobile?.second?.let { runCatching { connectivity.unregisterNetworkCallback(it) } }
                runCatching { near.close() }
            }
        }
    }

    /** A line for one stream, over [mobile] or the network of the control line, and only while there is one. */
    private fun dialStream(stream: String, got: Long, mobile: Network?): LinkLine {
        awake.acquire(TRAFFIC_WAKE_MS)
        val line = control ?: throw IOException("no control line")
        try {
            return dialer.dial("/stream/$stream", mobile ?: line.network, "X-Got: $got")
        } catch (e: LinkOver) {
            throw e
        } catch (e: IOException) {
            probe()
            throw e
        }
    }

    /** Only traffic keeps the phone awake: adb's connection stays open all day. */
    private fun stayAwake() {
        val now = SystemClock.elapsedRealtime()
        if (now - awakeMs > TRAFFIC_WAKE_MS / 2) {
            awakeMs = now
            awake.acquire(TRAFFIC_WAKE_MS)
        }
    }

    private companion object {
        const val TAG = FocusDeviceAdminReceiver.TAG
        const val ANSWER_MS = 15_000

        /** A missed ping of relay.py (PING_S = 240) and some slack. */
        const val SILENT_MS = 280_000L

        /** How long the PC may take to answer when this phone asks. */
        const val PROBE_MS = 10_000L

        /** A dial or a line younger than this proves nothing about the network. */
        const val FRESH_MS = 3_000L
        const val STEADY_MS = 10_000L

        /** How often a line on mobile data checks whether the usual network works again. */
        const val FALLBACK_MS = 300_000L

        /** How long the phone stays awake after adb traffic. */
        const val TRAFFIC_WAKE_MS = 30_000L
    }
}
