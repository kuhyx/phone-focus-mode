package com.kuhy.focus_owner

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * Uninstalls the apps of [FocusPolicy.bannedPackages] (all food delivery) as soon as they are on the phone.
 *
 * On 2026-12-29 Play installed Uber Eats and it could be opened for four minutes, until the next pass blocked it. So
 * [HomeWatchService], which always runs, listens for installs, and every pass sweeps once more.
 *
 * With the role the app does it itself: hidden at once, then uninstalled without a question. Without the role Android
 * would ask him first, so phone_link/standin.sh does it: [WAKE_TAG] in the log wakes it, and it reads the names from
 * [StandInList].
 */
internal class BannedApps(private val context: Context) {
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val added = intent.data?.schemeSpecificPart ?: return
            runCatching { if (FocusPolicy.load(context).isBanned(added)) sweep() }
                .onFailure { Log.e(FocusDeviceAdminReceiver.TAG, "install of $added not checked", it) }
        }
    }

    fun watch() {
        val installs = IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply { addDataScheme("package") }
        ContextCompat.registerReceiver(context, receiver, installs, ContextCompat.RECEIVER_NOT_EXPORTED)
        runCatching { sweep() }.onFailure { Log.e(FocusDeviceAdminReceiver.TAG, "banned apps not swept", it) }
    }

    fun stop() {
        runCatching { context.unregisterReceiver(receiver) }
    }

    fun sweep() {
        val bridge = DevicePolicyBridge(context)
        val found = installed(context)
        if (found.isEmpty()) return
        if (!bridge.isDeviceOwner()) {
            Log.w(WAKE_TAG, "remove $found")
            return
        }
        for (app in found) {
            // First, so that it cannot be opened while the uninstall runs or if Android refuses it.
            bridge.setApplicationHidden(app, true)
            runCatching { context.packageManager.packageInstaller.uninstall(app, nobody(app).intentSender) }
                .onSuccess { Log.w(FocusDeviceAdminReceiver.TAG, "uninstalling banned $app") }
                .onFailure { Log.e(FocusDeviceAdminReceiver.TAG, "banned $app stays, hidden", it) }
        }
    }

    /** Android wants somebody to tell the result to. Nobody needs it: the next pass tries again. */
    private fun nobody(app: String): PendingIntent = PendingIntent.getBroadcast(
        context,
        app.hashCode(),
        Intent("${context.packageName}.UNINSTALLED").setPackage(context.packageName),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
    )

    companion object {
        /** phone_link/standin.sh waits for this tag. */
        const val WAKE_TAG = "FocusBanned"

        /** The banned apps on the phone. A hidden one counts as uninstalled for Android, so those are asked for too. */
        fun installed(context: Context): List<String> = runCatching {
            val policy = FocusPolicy.load(context)
            context.packageManager.getInstalledApplications(PackageManager.MATCH_UNINSTALLED_PACKAGES)
                .filter { it.flags and ApplicationInfo.FLAG_SYSTEM == 0 && policy.isBanned(it.packageName) }
                .map { it.packageName }
                .sorted()
        }.getOrDefault(emptyList())
    }
}
