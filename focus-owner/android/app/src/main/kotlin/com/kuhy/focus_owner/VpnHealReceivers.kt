package com.kuhy.focus_owner

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Runs [VpnRouteHealer] once a minute while the phone is awake.
 *
 * Non-wakeup (`RTC`) on purpose: it never wakes a sleeping phone (no battery
 * cost, and nobody is using the network then), and a non-wakeup alarm that
 * fell due during sleep is delivered the moment the phone wakes -- so the
 * check runs right when the user picks the phone up. Self-rearming from
 * [VpnRouteReceiver]; every enforcement pass re-arms it too, which covers
 * reboots, installs and a lost alarm.
 *
 * Replaces a PendingIntent network callback, measured useless on the Pixel
 * (2026-12-04): it fired once, right at registration, and Android then
 * released it, so it never saw an actual network change.
 */
internal object VpnCheckAlarm {
    const val INTERVAL_MS: Long = 60_000
    private const val REQUEST_CODE = 0x7670 // distinct from EnforcementScheduler's

    fun arm(context: Context) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val pending = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            Intent(context, VpnRouteReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val at = System.currentTimeMillis() + INTERVAL_MS
        runCatching { alarms.setExact(AlarmManager.RTC, at, pending) }
            .recoverCatching { alarms.set(AlarmManager.RTC, at, pending) }
            .onFailure { Log.w(FocusDeviceAdminReceiver.TAG, "vpn check alarm not armed", it) }
    }
}

/** The minute alarm: re-arm first (a crash must not end the chain), then check. */
class VpnRouteReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        VpnCheckAlarm.arm(app)
        // Rides the minute alarm so a killed arrival watcher is back within
        // a minute of the phone waking, not at the next 15-minute pass.
        HomeWatchService.ensureRunning(app)
        val pending = goAsync()
        Thread {
            try {
                val bridge = DevicePolicyBridge(app)
                if (bridge.isDeviceOwner()) {
                    // A background broadcast may run 60 s under goAsync; the
                    // worst case (two samples + confirm + full bounce) is ~40 s.
                    val outcome = VpnRouteHealer(app).checkAndHeal(bridge)
                    if (outcome.startsWith("ok")) {
                        Log.d(FocusDeviceAdminReceiver.TAG, "vpn check: $outcome")
                    } else {
                        Log.i(FocusDeviceAdminReceiver.TAG, "vpn check: $outcome")
                    }
                }
            } catch (e: Exception) {
                Log.e(FocusDeviceAdminReceiver.TAG, "vpn check failed", e)
            } finally {
                pending.finish()
            }
        }.start()
    }
}

/**
 * Manual heal, no probe: the same bounce [VpnRouteHealer] does on a confirmed
 * fault, for testing the bounce on the device. Shell-only (the manifest
 * requires DUMP, which apps cannot hold):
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
