package com.kuhy.focus_owner

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import android.os.PowerManager
import android.util.Log
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

/**
 * Keeps the always-on VPN (since 2026-12-20 our own [DnsFilterVpnService],
 * lockdown off) actually carrying traffic, so nobody ever has to restart it
 * by hand. Written after the 2026-12-04 RethinkDNS v0.5.7 failure below
 * (upstream celzero/rethink-app#3184 / #3266); the dead-routes branch cannot
 * happen without lockdown but stays as a guard. The end-to-end probe (HTTPS
 * through the filter's DNS) is now the hang detector.
 *
 * Rethink rebuilt its tunnel under the same name `tun0` (ifindex 52 -> 53)
 * while its VPN network stayed CONNECTED. Android only re-adds routes when the
 * interface *name* changes, so the policy rules kept pointing at the dead
 * interface's empty table and every app's traffic fell through to the
 * lockdown `prohibit` rule: connect() -> EACCES, the whole phone offline for
 * hours. Re-pinning the same package does not help: Android skips the
 * restart while the VPN reports connected. Clearing the always-on package and
 * pinning it again does: the VPN is revoked and restarted as a fresh network
 * with fresh routes (the upstream workaround, done by DPM).
 *
 * Checked every minute the phone is awake ([VpnCheckAlarm]) and every pass.
 * Faults handled: VPN down ([restartIfDown]), dead routes and a hung tunnel
 * ([diagnose]). This app is inside the lockdown ranges itself, so its own
 * probes see the fault exactly as every other app does.
 */
internal class VpnRouteHealer(private val context: Context) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private var lastRouteError: String? = null

    /** Blocking (up to ~40 s): call off the main thread. Returns what it did. */
    fun checkAndHeal(bridge: DevicePolicyBridge): String {
        // One check at a time: the minute alarm and a pass must not both bounce.
        if (!RUNNING.tryLock()) return "check already running"
        try {
            return checkLocked(bridge)
        } finally {
            RUNNING.unlock()
        }
    }

    private fun checkLocked(bridge: DevicePolicyBridge): String {
        val vpn = bridge.alwaysOnVpnPackage() ?: return "no always-on VPN"
        if (!vpnConnected()) return restartIfDown(bridge, vpn)
        val first = diagnose(sample(), endToEndProven())
        if (first == VpnFault.NONE) {
            if (prefs.getInt(KEY_STREAK, 0) != 0) prefs.edit().putInt(KEY_STREAK, 0).apply()
            return "ok (route probe: ${lastRouteError ?: "connected"})"
        }
        // A tunnel mid-restart fails for a moment too: confirm before acting.
        Thread.sleep(CONFIRM_DELAY_MS)
        if (!vpnConnected()) return "VPN reconnecting after $first"
        val second = diagnose(sample(), endToEndProven())
        val streak = prefs.getInt(KEY_STREAK, 0)
        val since = System.currentTimeMillis() - prefs.getLong(KEY_LAST_HEAL, 0L)
        if (!shouldHeal(first, second, since, streak)) {
            return "fault $first/$second held (streak $streak, ${since / 1000}s since last heal)"
        }
        prefs.edit()
            .putLong(KEY_LAST_HEAL, System.currentTimeMillis())
            .putInt(KEY_STREAK, streak + 1)
            .commit()
        val outcome = bounce(bridge, vpn)
        Log.w(FocusDeviceAdminReceiver.TAG, "VPN $second: $outcome")
        return "$second: $outcome"
    }

    /**
     * Pinned but down (e.g. the VPN app stopped itself): re-pinning makes
     * Android start it. Confirmed first, since the VPN app reconnects on its
     * own after a network switch, and rate-limited: re-pins are cheap but the
     * VPN app restarts its adapter on each.
     */
    private fun restartIfDown(bridge: DevicePolicyBridge, vpn: String): String {
        Thread.sleep(CONFIRM_DELAY_MS)
        if (vpnConnected()) return "VPN reconnected by itself"
        val since = System.currentTimeMillis() - prefs.getLong(KEY_LAST_REPIN, 0L)
        if (since < REPIN_GAP_MS) return "VPN down, re-pinned ${since / 1000}s ago"
        prefs.edit().putLong(KEY_LAST_REPIN, System.currentTimeMillis()).apply()
        // Always lockdown OFF here: the VPN is our own DNS filter, and
        // re-pinning must never be the thing that cuts the phone off.
        val failure = bridge.setAlwaysOnVpn(vpn, lockdown = false)
        val outcome = "VPN down: " + (failure?.let { "re-pin failed: $it" } ?: "re-pinned to start it")
        Log.w(FocusDeviceAdminReceiver.TAG, outcome)
        return outcome
    }

    /**
     * Clear + re-pin, then make sure the VPN actually came back. Measured
     * 2026-12-04 (Rethink v0.5.7): the revoke is handled as a user stop, and
     * Android's start request lands while that stop is still running and is
     * dropped, leaving the VPN down under lockdown (phone offline). A plain
     * re-pin once the stop has finished starts it (measured: up in < 2 s).
     * Lockdown stays on throughout, except for the two binder calls.
     */
    fun bounce(bridge: DevicePolicyBridge, vpn: String): String {
        val lockdown = bridge.alwaysOnVpnLockdown()
        bridge.bounceAlwaysOnVpn(vpn, lockdown)?.let { return "heal failed: $it" }
        for (attempt in 1..RESTART_ATTEMPTS) {
            Thread.sleep(RESTART_WAIT_MS)
            if (vpnConnected()) return "healed: re-pinned $vpn, VPN back after ${attempt - 1} extra re-pins"
            bridge.setAlwaysOnVpn(vpn, lockdown)
        }
        Thread.sleep(RESTART_WAIT_MS)
        return if (vpnConnected()) "healed: re-pinned $vpn, VPN back after $RESTART_ATTEMPTS extra re-pins"
        else "heal incomplete: $vpn still down after $RESTART_ATTEMPTS re-pins (next check retries)"
    }

    /**
     * Any connected VPN network, not `activeNetwork`: that is null whenever
     * Android blocks this app (doze), which would read as "VPN down".
     */
    @Suppress("DEPRECATION")
    private fun vpnConnected(): Boolean = runCatching {
        cm.allNetworks.any { net ->
            cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true &&
                cm.getNetworkInfo(net)?.isConnected == true
        }
    }.getOrDefault(false)

    /** Android validated a non-VPN network itself (its probe bypasses the VPN). */
    @Suppress("DEPRECATION")
    private fun underlyingValidated(): Boolean = runCatching {
        cm.allNetworks.any { net ->
            val caps = cm.getNetworkCapabilities(net) ?: return@any false
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
    }.getOrDefault(false)

    private fun sample(): VpnSample {
        val route = routeProbe()
        val e2e = if (route == ProbeResult.DENIED || !endToEndMeasurable()) null else endToEnd()
        if (e2e == true) prefs.edit().putLong(KEY_E2E_OK, System.currentTimeMillis()).apply()
        return VpnSample(route, e2e, underlyingValidated = e2e == false && underlyingValidated())
    }

    private fun endToEndProven(): Boolean =
        System.currentTimeMillis() - prefs.getLong(KEY_E2E_OK, 0L) < E2E_PROVEN_WINDOW_MS

    /** Raw IP, no DNS: the fault is in routing, and DNS failure would mask it. */
    private fun routeProbe(): ProbeResult {
        val error = runCatching {
            Socket().use {
                it.connect(InetSocketAddress(InetAddress.getByAddress(PROBE_IP), 443), PROBE_TIMEOUT_MS)
            }
        }.exceptionOrNull()
        lastRouteError = error?.let { "${it::class.java.simpleName}: ${it.message}" }
        return classifyProbeFailure(error)
    }

    /**
     * Only when a failure would mean something: screen on, no doze, and
     * Android not blocking this app's network (data saver and friends).
     */
    @Suppress("DEPRECATION")
    private fun endToEndMeasurable(): Boolean = runCatching {
        val power = context.getSystemService(PowerManager::class.java)
        if (!power.isInteractive || power.isDeviceIdleMode) return false
        val info = cm.activeNetworkInfo ?: return false
        info.detailedState != NetworkInfo.DetailedState.BLOCKED
    }.getOrDefault(false)

    /** HTTPS 204 through the VPN (its DNS too), under a hard deadline: DNS has none. */
    private fun endToEnd(): Boolean = runCatching {
        val fetch = E2E_EXECUTOR.submit<Boolean> {
            val conn = URL(E2E_URL).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = E2E_TIMEOUT_MS
                conn.readTimeout = E2E_TIMEOUT_MS
                conn.instanceFollowRedirects = false
                conn.useCaches = false
                conn.responseCode == 204
            } finally {
                conn.disconnect()
            }
        }
        try {
            fetch.get(E2E_DEADLINE_MS, TimeUnit.MILLISECONDS)
        } finally {
            fetch.cancel(true)
        }
    }.getOrDefault(false)

    companion object {
        private val RUNNING = ReentrantLock()
        private val E2E_EXECUTOR = Executors.newCachedThreadPool { r ->
            Thread(r, "vpn-e2e-probe").apply { isDaemon = true }
        }
        private const val CONFIRM_DELAY_MS: Long = 5_000
        private const val RESTART_WAIT_MS: Long = 3_000
        private const val RESTART_ATTEMPTS = 4
        private const val REPIN_GAP_MS: Long = 2 * 60 * 1000

        // EACCES is immediate; a healthy tunnel either connects or (Rethink
        // drops raw-IP flows) times out, and both just mean "not denied".
        private const val PROBE_TIMEOUT_MS = 1_500
        private val PROBE_IP = byteArrayOf(1, 1, 1, 1)
        private const val E2E_URL = "https://www.google.com/generate_204"
        private const val E2E_TIMEOUT_MS = 4_000
        private const val E2E_DEADLINE_MS: Long = 7_000
        private const val E2E_PROVEN_WINDOW_MS: Long = 24 * 60 * 60 * 1000
        private const val PREFS = "vpn_route_healer"
        private const val KEY_LAST_HEAL = "last_heal_ms"
        private const val KEY_STREAK = "failed_heal_streak"
        private const val KEY_LAST_REPIN = "last_repin_ms"
        private const val KEY_E2E_OK = "last_e2e_ok_ms"
    }
}
