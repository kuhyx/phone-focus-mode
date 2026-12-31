package com.kuhy.focus_owner

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import java.net.NetworkInterface
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Blocks tethering at home, and carries out the PC's [UsbLease], also without the device-owner role.
 *
 * Measured on his Pixel 6a with Android 17 (2026-12-30): with [SUPPORTED] 0, Android refuses to start tethering of any
 * kind, but the adb shell can still put USB into its network mode, and a running one goes on. So that setting is the
 * block, phone_link/standin.sh starts USB during a lease, and [cut] ends it from here, with no script needed.
 */
internal object UsbTether {
    private const val SUPPORTED = "tether_supported"

    /** Which USB network mode Android uses: 0 is RNDIS, 1 is NCM, unset is NCM here. A change ends running USB tethering. */
    private const val USB_MODE = "tether_force_usb_functions"
    private const val CUT_MS = 5_000L

    /** Whether the last pass did not prove that he is away. */
    private const val KEY_AT_HOME = "tether_at_home"
    private const val KEY_LEASE_BOOT = "usb_lease_boot"
    private const val KEY_LEASE_UNTIL = "usb_lease_until"
    private const val KEY_RUNNING = "usb_lease_running"
    private const val CHANNEL_ID = "focus_usb"
    private const val NOTIFICATION_ID = 3
    private val cutting = AtomicBoolean(false)

    /**
     * What the script asks. [toCut] names kinds that run although they are blocked, from before he came home: this app
     * may not stop those, but the script may.
     */
    data class Now(val open: Boolean, val toCut: List<String>)

    /** Brings the phone's settings, the alarm and the notification in line with the lease. */
    @Synchronized
    fun check(context: Context): Now {
        val leftMs = leftMs(context)
        val open = leftMs > 0
        val blocked = open || prefs(context).getBoolean(KEY_AT_HOME, true)
        val running = running(context)
        block(context, blocked, open, running)
        if (open) alarm(context, SystemClock.elapsedRealtime() + leftMs)
        tell(context, open)
        return Now(open, if (blocked) toCut(running) else emptyList())
    }

    /** After each pass. */
    fun onPass(context: Context, atHome: Boolean): Now {
        prefs(context).edit().putBoolean(KEY_AT_HOME, atHome).apply()
        return check(context)
    }

    /** Only [AdbReceiver] calls this: [on] starts the lease or makes it last its full length again, else it ends now. */
    @Synchronized
    fun lease(context: Context, on: Boolean) {
        val wasOpen = leftMs(context) > 0
        prefs(context).edit()
            .putInt(KEY_LEASE_BOOT, boot(context))
            .putLong(KEY_LEASE_UNTIL, if (on) SystemClock.elapsedRealtime() + UsbLease.LENGTH_MS else 0)
            .apply()
        check(context)
        // The script sleeps until this tag is logged, or for 20 s.
        if (on != wasOpen) Log.i(BannedApps.WAKE_TAG, "usb lease ${if (on) "on" else "off"}")
    }

    private fun leftMs(context: Context): Long = prefs(context)
        .let { UsbLease(it.getInt(KEY_LEASE_BOOT, -1), it.getLong(KEY_LEASE_UNTIL, 0)) }
        .leftMs(boot(context), SystemClock.elapsedRealtime())

    private fun boot(context: Context) =
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)

    private fun block(context: Context, blocked: Boolean, open: Boolean, running: List<String>) {
        val resolver = context.contentResolver
        val supported = if (blocked) 0 else 1
        runCatching {
            if (Settings.Global.getInt(resolver, SUPPORTED, 1) != supported) {
                Settings.Global.putInt(resolver, SUPPORTED, supported)
                Log.i(FocusDeviceAdminReceiver.TAG, "$SUPPORTED=$supported")
            }
        }.onFailure { Log.w(FocusDeviceAdminReceiver.TAG, "$SUPPORTED not written", it) }
        // With the role, this lock covers all kinds at once, so it has to go while USB may run; the setting above stays.
        DevicePolicyBridge(context).setTetheringBlocked(blocked && !open)
        if (blocked && !open && running.any(::isUsb)) cut(context)
    }

    /** The network interfaces that share the phone's internet now. */
    private fun running(context: Context): List<String> = stillUp(
        context.registerReceiver(null, IntentFilter("android.net.conn.TETHER_STATE_CHANGED"))
            ?.getStringArrayListExtra("tetherArray").orEmpty(),
    ) { NetworkInterface.getByName(it)?.isUp ?: false }

    /**
     * Those of [named] that are up. When USB leaves its network mode, Android goes on naming ncm0 in that broadcast, and
     * ncm0 stays there but down (measured on 2026-12-30): without this, each pass would reset USB for nothing. A failed
     * look counts as up.
     */
    internal fun stillUp(named: List<String>, isUp: (String) -> Boolean): List<String> =
        named.filter { name -> runCatching { isUp(name) }.getOrDefault(true) }

    internal fun isUsb(networkInterface: String): Boolean =
        listOf("ncm", "rndis", "usb").any(networkInterface::startsWith)

    internal fun toCut(running: List<String>): List<String> = running.filterNot(::isUsb)
        .map { if (it.startsWith("bt")) "bluetooth" else "wifi" }.distinct()

    /** Ends running USB tethering. The next [check] sees if it did not work, and does it again. */
    private fun cut(context: Context) {
        if (!cutting.compareAndSet(false, true)) return
        val resolver = context.applicationContext.contentResolver
        Thread {
            runCatching {
                if (Settings.Global.getInt(resolver, USB_MODE, 1) != 0) {
                    Settings.Global.putInt(resolver, USB_MODE, 0)
                    // Android looks at the setting a little later, so an immediate way back would be no change.
                    Thread.sleep(CUT_MS)
                }
                Settings.Global.putInt(resolver, USB_MODE, 1)
                Log.i(FocusDeviceAdminReceiver.TAG, "USB tethering cut")
            }.onFailure { Log.w(FocusDeviceAdminReceiver.TAG, "USB tethering not cut", it) }
            cutting.set(false)
        }.start()
    }

    private fun alarm(context: Context, atElapsedMs: Long) {
        val pending = PendingIntent.getBroadcast(
            context, 0, Intent(context, UsbLeaseAlarm::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        runCatching {
            context.getSystemService(AlarmManager::class.java)
                .setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, atElapsedMs, pending)
        }.onFailure { Log.w(FocusDeviceAdminReceiver.TAG, "no alarm for the end of the USB lease", it) }
    }

    /** One that stays while the PC is on the phone's internet, and one when that is over. */
    private fun tell(context: Context, open: Boolean) {
        if (open == prefs(context).getBoolean(KEY_RUNNING, false)) return
        prefs(context).edit().putBoolean(KEY_RUNNING, open).apply()
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "USB", NotificationManager.IMPORTANCE_DEFAULT),
        )
        val note = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(if (open) R.drawable.ic_usb else android.R.drawable.ic_lock_lock)
            .setContentTitle(if (open) "USB" else "Blocked")
            .setOngoing(open)
            .setContentIntent(
                PendingIntent.getActivity(
                    context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        // Another id for the end, so that it sounds even though the running one was already there.
        manager.cancel(if (open) NOTIFICATION_ID + 1 else NOTIFICATION_ID)
        manager.notify(if (open) NOTIFICATION_ID else NOTIFICATION_ID + 1, note.build())
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(EnforcementRunner.PREFS_NAME, Context.MODE_PRIVATE)
}

/** Fires when the lease runs out. */
class UsbLeaseAlarm : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        UsbTether.check(context.applicationContext)
    }
}
