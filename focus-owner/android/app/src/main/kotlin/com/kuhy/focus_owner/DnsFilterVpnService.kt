package com.kuhy.focus_owner

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.system.OsConstants
import android.util.Log
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * The phone's own DNS filter: a split-tunnel VPN that carries one /32 route,
 * the fake DNS server, and nothing else. Every other packet bypasses it, so
 * the VPN cannot slow or break general traffic.
 *
 * No server of ours is involved. Blocked names are answered here (NXDOMAIN),
 * the rest is forwarded to the DNS servers of the underlying Wi-Fi or mobile
 * network ([UnderlyingDns]). Runs in its own `:dns` process, and fails open:
 * on any fatal error the tunnel is closed, so DNS goes back to the network's
 * own. The device owner pins it always-on with lockdown OFF.
 */
class DnsFilterVpnService : VpnService() {
    private var tun: ParcelFileDescriptor? = null
    private var reader: Thread? = null
    private var pool: ThreadPoolExecutor? = null
    private var upstream: UnderlyingDns? = null
    private var exemptUids = emptySet<Int>()
    private var accessibility: AccessibilityWatch? = null

    /** An app that was not there when the tunnel started is not exempt from it yet. */
    private val installs = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val app = intent.data?.schemeSpecificPart
            val uid = intent.getIntExtra(Intent.EXTRA_UID, -1)
            if (tun == null || !needsNewExemption(app, uid, exemptUids)) return
            // Only a full restart: Android keeps the old exemptions when a live
            // VPN sets up its tunnel again (emulator, API 36, 2026-12-24).
            val own = applicationContext
            Thread {
                val outcome = runCatching { VpnRouteHealer(own).bounce(DevicePolicyBridge(own), packageName) }
                Log.i(TAG, "restarting to exempt $app: $outcome")
            }.start()
        }
    }

    override fun onCreate() {
        super.onCreate()
        val filter = IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply { addDataScheme("package") }
        registerReceiver(installs, filter, Context.RECEIVER_NOT_EXPORTED)
        // A fault in the watch must not take the filter down; the regular pass still does the same.
        accessibility = runCatching { AccessibilityWatch(applicationContext, DevicePolicyBridge(applicationContext).appGuard) }
            .onFailure { Log.e(TAG, "no accessibility watch", it) }.getOrNull()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Started again (always-on re-bind, the healer): keep the live tunnel.
        if (tun == null) start()
        return START_STICKY
    }

    private fun start() {
        try {
            val core = buildCore()
            val fd = Builder()
                .setSession("focus-owner DNS filter")
                .addAddress(CLIENT_ADDRESS, 32)
                .addDnsServer(DNS_ADDRESS)
                .addRoute(DNS_ADDRESS, 32)
                .setMtu(MTU)
                // Android calls a VPN metered unless told otherwise, so on Wi-Fi
                // every app behind the filter saw a data cap (2026-12-24: Firma
                // skipped its backup copy). false: as the network below, so
                // mobile data stays metered.
                .also { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) it.setMetered(false) }
                // Without these Android adds `::/0 unreachable` to the VPN's
                // routes (measured 2026-12-20), which would cut IPv6 off. Both
                // families must bypass the tunnel; only the DNS /32 enters it.
                .allowFamily(OsConstants.AF_INET)
                .allowFamily(OsConstants.AF_INET6)
                .setBlocking(true)
                .also(::exempt)
                .establish()
            if (fd == null) {
                Log.e(TAG, "establish() returned null: VPN permission missing")
                stopSelf()
                return
            }
            tun = fd
            val workers = ThreadPoolExecutor(
                WORKERS, WORKERS, 30, TimeUnit.SECONDS, ArrayBlockingQueue(QUEUE),
                ThreadPoolExecutor.DiscardPolicy(),
            )
            pool = workers
            reader = Thread({ pump(fd, core, workers) }, "dns-tun-reader").also { it.start() }
            Log.i(TAG, "DNS filter up")
        } catch (e: Exception) {
            Log.e(TAG, "DNS filter failed to start; staying open", e)
            shutDown()
            stopSelf()
        }
    }

    /**
     * Keeps [FILTER_EXEMPT] outside the VPN. Never allowBypass(): that would let
     * every app around the filter.
     */
    private fun exempt(builder: Builder) {
        val uids = mutableSetOf<Int>()
        for (app in FILTER_EXEMPT) {
            try {
                builder.addDisallowedApplication(app)
                // The flag: the sweep may hide the app right now.
                uids += packageManager.getPackageUid(app, PackageManager.MATCH_UNINSTALLED_PACKAGES)
            } catch (e: PackageManager.NameNotFoundException) {
                Log.i(TAG, "$app is not there: not exempted")
            }
        }
        exemptUids = uids
    }

    private fun buildCore(): DnsFilterCore {
        val text = assets.open(POLICY_ASSET).bufferedReader().use { it.readText() }
        val policy = FocusPolicyParser.parse(text)
        val list = DnsBlocklist(policy.dnsBlockedDomains, policy.dnsBlockedExactHosts)
        Log.i(TAG, "loaded ${list.size} DNS rules")
        val cm = getSystemService(ConnectivityManager::class.java)
        val dns = UnderlyingDns(cm) { protect(it) }
        dns.start()
        upstream = dns
        return DnsFilterCore(list, dns, ipv4(10, 111, 222, 2), MTU)
    }

    private fun pump(fd: ParcelFileDescriptor, core: DnsFilterCore, workers: ThreadPoolExecutor) {
        val input = FileInputStream(fd.fileDescriptor)
        val output = FileOutputStream(fd.fileDescriptor)
        val buf = ByteArray(MTU + SLACK)
        try {
            while (!Thread.currentThread().isInterrupted) {
                val n = input.read(buf)
                if (n < 0) break
                if (n == 0) continue
                val packet = buf.copyOf(n)
                workers.execute { reply(core, packet, output) }
            }
        } catch (e: Exception) {
            Log.w(TAG, "tun reader ended: ${e.message}")
        }
        // The tunnel is dead or closed: leave the phone on its own DNS, unless
        // a restart has put a new one in its place.
        Handler(Looper.getMainLooper()).post {
            if (tun === fd) {
                shutDown()
                stopSelf()
            }
        }
    }

    private fun reply(core: DnsFilterCore, packet: ByteArray, output: FileOutputStream) {
        try {
            val out = core.handle(packet, packet.size) ?: return
            synchronized(output) { output.write(out) }
        } catch (e: Exception) {
            Log.w(TAG, "dns packet dropped: ${e.message}")
        }
    }

    private fun shutDown() {
        runCatching { upstream?.stop() }
        upstream = null
        runCatching { pool?.shutdownNow() }
        pool = null
        runCatching { tun?.close() }
        tun = null
        reader?.interrupt()
        reader = null
    }

    override fun onRevoke() {
        shutDown()
        stopSelf()
    }

    override fun onDestroy() {
        unregisterReceiver(installs)
        accessibility?.stop()
        shutDown()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "FocusDns"
        const val POLICY_ASSET = "flutter_assets/assets/policy.json"
        const val CLIENT_ADDRESS = "10.111.222.1"
        const val DNS_ADDRESS = "10.111.222.2"
        const val MTU = 1500
        const val SLACK = 64
        const val WORKERS = 6
        const val QUEUE = 128
    }
}
