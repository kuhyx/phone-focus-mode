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
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.net.NetworkInterface
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Keeps [UsbWindows] on the phone and carries it out, also without the device-owner role.
 *
 * Measured on his Pixel 6a with Android 17 (2026-12-30): with [SUPPORTED] 0, Android refuses to start tethering of any
 * kind, but the adb shell can still put USB into its network mode, and a running one goes on. So that setting is the
 * block, phone_link/standin.sh starts USB in a window, and [cut] ends it from here, with no script needed.
 */
internal object UsbTether {
    private const val SUPPORTED = "tether_supported"

    /** Which USB network mode Android uses: 0 is RNDIS, 1 is NCM, unset is NCM here. A change ends running USB tethering. */
    private const val USB_MODE = "tether_force_usb_functions"
    private const val CUT_MS = 5_000L

    /** Whether the last pass did not prove that he is away. */
    private const val KEY_AT_HOME = "tether_at_home"
    private const val KEY_RUNNING = "usb_window_running"
    private const val SAVE_MS = 60_000L
    private const val CHANNEL_ID = "focus_usb"
    private const val NOTIFICATION_ID = 3
    private val cutting = AtomicBoolean(false)

    /**
     * What the screen and the script ask. [windows] is null without a readable state. [toCut] names kinds that run
     * although they are blocked, from before he came home: this app may not stop those, but the script may.
     */
    data class Now(val windows: UsbWindows?, val open: Boolean, val toCut: List<String>)

    /** Closes what is over, and brings the phone's settings, the alarm and the notification in line. */
    @Synchronized
    fun check(context: Context): Now {
        val now = clocks(context)
        val saved = load(context)
        val windows = saved?.at(now)
        val before = saved?.run
        val run = windows?.run
        if (windows != null && before != null &&
            (run == null || run.boot != before.boot || run.elapsedMs - before.elapsedMs >= SAVE_MS)
        ) {
            save(context, windows)
        }
        val open = windows?.open(now) ?: false
        val blocked = run != null || prefs(context).getBoolean(KEY_AT_HOME, true)
        val running = running(context)
        block(context, blocked, open, running)
        windows?.nextChangeMs(now)?.let { alarm(context, now.elapsedMs + it) }
        tell(context, run, open)
        return Now(windows, open, if (blocked) toCut(running) else emptyList())
    }

    /** After each pass. */
    fun onPass(context: Context, atHome: Boolean): Now {
        prefs(context).edit().putBoolean(KEY_AT_HOME, atHome).apply()
        return check(context)
    }

    /** One of the changes that [UsbWindows] allows; false if it does not. */
    @Synchronized
    fun change(context: Context, how: UsbWindows.(Clocks, ZoneId) -> UsbWindows?): Boolean {
        val now = clocks(context)
        val changed = load(context)?.at(now)?.how(now, ZoneId.systemDefault()) ?: return false
        save(context, changed)
        check(context)
        // The script sleeps until this tag is logged, or for 20 s.
        Log.i(BannedApps.WAKE_TAG, "usb window changed")
        return true
    }

    /** Only [AdbReceiver] asks this, and only while there is no readable state: it must not give a used window back. */
    @Synchronized
    fun setUp(context: Context, switchFrom: LocalDate): Boolean {
        if (load(context) != null) return false
        save(context, UsbWindows(switchFrom))
        check(context)
        return true
    }

    fun switchDue(context: Context, windows: UsbWindows): Boolean =
        windows.switchDue(clocks(context), ZoneId.systemDefault())

    /** Missing, cut off or changed into nonsense: all of it is null, and null allows nothing. */
    private fun load(context: Context): UsbWindows? =
        runCatching { UsbWindows.parse(String(file(context).readFully())) }.getOrNull()

    private fun save(context: Context, windows: UsbWindows) {
        val file = file(context)
        val out = file.startWrite()
        runCatching { out.write(windows.toJson().toByteArray()) }
            .onSuccess { file.finishWrite(out) }
            .onFailure { file.failWrite(out); throw it }
    }

    private fun file(context: Context) = AtomicFile(File(context.filesDir, "usb_windows.json"))

    private fun clocks(context: Context) = Clocks(
        boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0),
        elapsedMs = SystemClock.elapsedRealtime(),
        wallMs = System.currentTimeMillis(),
        networkMs = runCatching { SystemClock.currentNetworkTimeClock().millis() }.getOrNull(),
    )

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
            context, 0, Intent(context, UsbWindowAlarm::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        runCatching {
            context.getSystemService(AlarmManager::class.java)
                .setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, atElapsedMs, pending)
        }.onFailure { Log.w(FocusDeviceAdminReceiver.TAG, "no alarm for the end of the USB window", it) }
    }

    /** The time left while USB is open, and one that stays when the window is over. */
    private fun tell(context: Context, run: UsbRun?, open: Boolean) {
        val wasRunning = prefs(context).getBoolean(KEY_RUNNING, false)
        if (run == null && !wasRunning) return
        if ((run != null) != wasRunning) prefs(context).edit().putBoolean(KEY_RUNNING, run != null).apply()
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "USB", NotificationManager.IMPORTANCE_DEFAULT),
        )
        val note = Notification.Builder(context, CHANNEL_ID)
            .setOnlyAlertOnce(run != null)
            .setContentIntent(
                PendingIntent.getActivity(
                    context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        if (run == null) {
            note.setSmallIcon(android.R.drawable.ic_lock_lock).setContentTitle("Blocked")
        } else {
            note.setSmallIcon(if (open) R.drawable.ic_usb else android.R.drawable.ic_lock_lock)
                .setContentTitle(if (open) "USB" else "Paused")
                .setOngoing(true)
                .setShowWhen(true)
                .setWhen(System.currentTimeMillis() + run.leftMs)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
        }
        // Another id for the end, so that it sounds even though the running one was already there.
        if (run == null) manager.cancel(NOTIFICATION_ID)
        manager.notify(if (run == null) NOTIFICATION_ID + 1 else NOTIFICATION_ID, note.build())
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(EnforcementRunner.PREFS_NAME, Context.MODE_PRIVATE)
}

/** Fires when a window ends or its daily hours begin or end. */
class UsbWindowAlarm : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        UsbTether.check(context.applicationContext)
    }
}
