package com.kuhy.focus_owner

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Heals the "VPN connected, routes gone" state the always-on lockdown VPN
 * falls into (measured 2026-12-04, RethinkDNS v0.5.7, upstream
 * celzero/rethink-app#3184 / #3266).
 *
 * Rethink rebuilt its tunnel under the same name `tun0` (ifindex 52 -> 53)
 * while its VPN network stayed CONNECTED. Android only re-adds routes when the
 * interface *name* changes, so the policy rules kept pointing at the dead
 * interface's empty table and every app's traffic fell through to the
 * lockdown `prohibit` rule: connect() -> EACCES, the whole phone offline for
 * hours. Re-pinning the same package (every pass) does not help: Android
 * skips the restart while the VPN reports connected. Clearing the always-on
 * package and pinning it again does: the VPN is revoked and restarted as a
 * fresh network with fresh routes (the upstream workaround, done by DPM).
 *
 * This app is inside the lockdown ranges itself, so its own probe sees the
 * fault exactly as every other app does.
 */
internal enum class ProbeResult { OK, DENIED, OTHER_FAILURE }

/**
 * EACCES on connect is the lockdown `prohibit` rule (the routing fault), not a
 * slow network. EPERM is deliberately NOT a denial: that is Android's own
 * firewall chains (doze, data saver, background restriction) blocking this
 * app, and bouncing the VPN would not fix it, only churn it every gap.
 */
internal fun classifyProbeFailure(error: Throwable?): ProbeResult {
    if (error == null) return ProbeResult.OK
    var e: Throwable? = error
    while (e != null) {
        val msg = e.message.orEmpty()
        if ("EACCES" in msg || "Permission denied" in msg) {
            return ProbeResult.DENIED
        }
        e = e.cause
    }
    return ProbeResult.OTHER_FAILURE
}

/** Heal only a confirmed fault: VPN up, denied twice, not healed in the last [minGapMs]. */
internal fun shouldHeal(
    vpnConnected: Boolean,
    first: ProbeResult,
    second: ProbeResult,
    msSinceLastHeal: Long,
    minGapMs: Long = VpnRouteHealer.MIN_HEAL_GAP_MS,
): Boolean = vpnConnected &&
    first == ProbeResult.DENIED &&
    second == ProbeResult.DENIED &&
    msSinceLastHeal >= minGapMs

internal class VpnRouteHealer(private val context: Context) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)

    /** Blocking (up to ~35 s): call off the main thread. Returns what it did. */
    fun checkAndHeal(bridge: DevicePolicyBridge): String {
        val vpn = bridge.alwaysOnVpnPackage() ?: return "no always-on VPN"
        if (!vpnConnected()) {
            // Pinned but down (e.g. the VPN app stopped itself): re-pinning
            // makes Android start it, as every pass's pin already does.
            val failure = bridge.setAlwaysOnVpn(vpn, bridge.alwaysOnVpnLockdown())
            return "VPN not connected: " + (failure?.let { "re-pin failed: $it" } ?: "re-pinned to start it")
        }
        val first = probe()
        if (first != ProbeResult.DENIED) return "probe $first${lastError?.let { " ($it)" }.orEmpty()}"
        // A tunnel mid-restart denies for a moment too: confirm before acting.
        Thread.sleep(CONFIRM_DELAY_MS)
        val second = probe()
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val since = System.currentTimeMillis() - prefs.getLong(KEY_LAST_HEAL, 0L)
        if (!shouldHeal(vpnConnected(), first, second, since)) return "no heal ($second, ${since}ms)"
        prefs.edit().putLong(KEY_LAST_HEAL, System.currentTimeMillis()).apply()
        val outcome = bounce(bridge, vpn)
        Log.w(FocusDeviceAdminReceiver.TAG, "VPN routes dead (EACCES while connected): $outcome")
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
        else "heal incomplete: $vpn still down after $RESTART_ATTEMPTS re-pins (next pass retries)"
    }

    private fun vpnConnected(): Boolean = runCatching {
        val net = cm.activeNetwork ?: return false
        cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
    }.getOrDefault(false)

    private var lastError: String? = null

    /** Raw IP, no DNS: the fault is in routing, and DNS failure would mask it. */
    private fun probe(): ProbeResult {
        val error = runCatching {
            Socket().use {
                it.connect(InetSocketAddress(InetAddress.getByAddress(PROBE_IP), 443), PROBE_TIMEOUT_MS)
            }
        }.exceptionOrNull()
        lastError = error?.let { "${it::class.java.simpleName}: ${it.message}" }
        return classifyProbeFailure(error)
    }

    /**
     * Wakes [VpnRouteReceiver] on every network change, even with this app
     * not running: the tunnel rebuild follows a network switch. Re-registered
     * every pass (same PendingIntent replaces), which also covers reboots.
     */
    fun watchNetworkChanges() {
        runCatching {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()
            cm.registerNetworkCallback(request, pendingIntent(context))
        }.onFailure { Log.w(FocusDeviceAdminReceiver.TAG, "network watch not registered", it) }
    }

    companion object {
        const val MIN_HEAL_GAP_MS: Long = 2 * 60 * 1000
        private const val CONFIRM_DELAY_MS: Long = 5_000
        private const val RESTART_WAIT_MS: Long = 3_000
        private const val RESTART_ATTEMPTS = 4
        private const val PROBE_TIMEOUT_MS = 3_000
        private val PROBE_IP = byteArrayOf(1, 1, 1, 1)
        private const val PREFS = "vpn_route_healer"
        private const val KEY_LAST_HEAL = "last_heal_ms"

        fun pendingIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, VpnRouteReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
    }
}

/** Network changed: settle, then check the routes off the main thread. */
class VpnRouteReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val app = context.applicationContext
        Thread {
            try {
                // Let the VPN finish reacting to the switch before judging it.
                Thread.sleep(SETTLE_MS)
                val bridge = DevicePolicyBridge(app)
                if (bridge.isDeviceOwner()) {
                    Log.i(FocusDeviceAdminReceiver.TAG, "vpn route check: ${VpnRouteHealer(app).checkAndHeal(bridge)}")
                }
            } catch (e: Exception) {
                Log.e(FocusDeviceAdminReceiver.TAG, "vpn route check failed", e)
            } finally {
                pending.finish()
            }
        }.start()
    }

    private companion object {
        // A background broadcast may run 60 s under goAsync; settle + two
        // probes + the confirm delay + a full bounce stays under that (~40 s).
        const val SETTLE_MS: Long = 2_000
    }
}

/**
 * Manual heal, no probe: the same bounce [VpnRouteHealer] does on a confirmed
 * fault. Shell-only (the manifest requires DUMP, which apps cannot hold):
 * `adb shell am broadcast -n com.kuhy.focus_owner/.VpnHealCommandReceiver`
 */
class VpnHealCommandReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val app = context.applicationContext
        Thread {
            try {
                val bridge = DevicePolicyBridge(app)
                val vpn = bridge.alwaysOnVpnPackage()
                val outcome = when {
                    !bridge.isDeviceOwner() -> "not device owner"
                    vpn == null -> "no always-on VPN"
                    else -> VpnRouteHealer(app).bounce(bridge, vpn)
                }
                Log.w(FocusDeviceAdminReceiver.TAG, "manual VPN heal: $outcome")
            } catch (e: Exception) {
                Log.e(FocusDeviceAdminReceiver.TAG, "manual VPN heal failed", e)
            } finally {
                pending.finish()
            }
        }.start()
    }
}
