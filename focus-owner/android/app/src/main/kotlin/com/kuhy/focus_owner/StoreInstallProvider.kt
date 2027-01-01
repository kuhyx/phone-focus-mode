package com.kuhy.focus_owner

import android.app.ActivityManager
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Installs an APK for kuhy's app store with no Android dialog (kuhy, 2026-12-22: "make it update automatically
 * without me having to click yes every time"): only the device owner may do that for an app the store did not
 * install itself. The app is then handed to the store, whose later updates need no help.
 *
 * Not a way past focus mode: it answers `com.kuhy.app_store` alone, signed with this app's own key, and
 * takes only APKs signed with that same key. This app itself is one of them (2026-12-23: a lockdown takes the
 * store's own right to install, so each update of this app wanted a tap): Android ends this process before it
 * can answer, and the store looks at the installed version instead.
 *
 * `com.kuhy.claude_phone` may ask too, for its own update alone (kuhy, 2026-12-23: "make it so that we dont need
 * to tap anything"): Claude builds that app on the phone, with a key that lives there. With that key it can
 * replace itself and nothing else, so it brings in no new app, and its night block stays.
 */
class StoreInstallProvider : ContentProvider() {
    /** After its own update this app counts as installed by itself; the store may update only what is the store's. */
    override fun onCreate(): Boolean {
        val ctx = requireNotNull(context)
        val pm = ctx.packageManager
        runCatching {
            if (pm.getInstallSourceInfo(ctx.packageName).installingPackageName == ctx.packageName) {
                pm.setInstallerPackageName(ctx.packageName, STORE)
            }
        }.onFailure { Log.w(TAG, "this app stays its own: ${it.message}") }
        return true
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val ctx = requireNotNull(context)
        val pm = ctx.packageManager
        // callingPackage is checked against the calling uid by Android.
        val itself = callingPackage?.takeIf { it == CLAUDE }
        if (itself != null) {
            if (method != "install") throw SecurityException("$itself may only update itself")
        } else if (callingPackage != STORE ||
            pm.checkSignatures(STORE, ctx.packageName) != PackageManager.SIGNATURE_MATCH
        ) {
            throw SecurityException("only the app store may ask")
        }
        val owner = ctx.getSystemService(DevicePolicyManager::class.java).isDeviceOwnerApp(ctx.packageName)
        return when (method) {
            "ready" -> answer(owner, null)
            "reopen" -> answer(owner && reopen(ctx), null)
            // No package: the store asks whether this app can do it at all.
            "open" -> answer(owner && extras?.getString("package").let { it == null || open(ctx, it) }, null)
            "closed" -> answer(windowClosed(), null)
            "install" -> {
                @Suppress("DEPRECATION")
                val apk = extras?.getParcelable<ParcelFileDescriptor>("apk")
                when {
                    !owner -> answer(false, "not the device owner")
                    apk == null -> answer(false, "no APK")
                    else -> asMyself { install(ctx, apk, itself) }
                }
            }
            else -> throw IllegalArgumentException(method)
        }
    }

    /** The store updates this app only while kuhy is not looking at it. */
    private fun windowClosed(): Boolean {
        val me = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(me)
        return me.importance > ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    private fun <T> asMyself(block: () -> T): T {
        val token = clearCallingIdentity()
        try {
            return block()
        } finally {
            restoreCallingIdentity(token)
        }
    }

    /** The store's own update closes it: a device owner may open it again from the background. */
    private fun reopen(ctx: Context): Boolean = open(ctx, STORE)

    /** The same for an app of kuhy's that was on the screen when its update closed it (kuhy, 2027-01-01). */
    private fun open(ctx: Context, pkg: String): Boolean = asMyself {
        val pm = ctx.packageManager
        if (pm.checkSignatures(pkg, ctx.packageName) != PackageManager.SIGNATURE_MATCH) return@asMyself false
        val intent = pm.getLaunchIntentForPackage(pkg) ?: return@asMyself false
        ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        true
    }

    /** [itself]: the app that updates itself; null for the store, which gets every app it brings in. */
    private fun install(ctx: Context, apk: ParcelFileDescriptor, itself: String?): Bundle {
        // Checked and installed from a private copy, which the caller cannot change in between.
        val file = File.createTempFile("store", ".apk", ctx.cacheDir)
        try {
            ParcelFileDescriptor.AutoCloseInputStream(apk).use { i -> file.outputStream().use { i.copyTo(it) } }
            val pkg = checkedPackage(ctx, file, itself) ?: return answer(false, "not an APK of kuhy's")
            val message = commit(ctx, file, pkg)
            if (message == null && itself == null) {
                runCatching { ctx.packageManager.setInstallerPackageName(pkg, STORE) }
                    .onFailure { Log.w(TAG, "$pkg stays ours: ${it.message}") }
            }
            Log.i(TAG, "$pkg: ${message ?: "installed"}")
            return answer(message == null, message)
        } catch (e: Exception) {
            Log.w(TAG, "install failed", e)
            return answer(false, e.message ?: e.javaClass.simpleName)
        } finally {
            file.delete()
        }
    }

    private fun checkedPackage(ctx: Context, file: File, itself: String?): String? {
        val pm = ctx.packageManager
        val signing = PackageManager.GET_SIGNING_CERTIFICATES
        val info = pm.getPackageArchiveInfo(file.path, signing) ?: return null
        val theirs = info.signingInfo?.apkContentsSigners?.toSet()
        val ours = pm.getPackageInfo(itself ?: ctx.packageName, signing).signingInfo?.apkContentsSigners?.toSet()
        return info.packageName.takeIf { mayInstall(theirs, ours) && mayReplace(itself, it) }
    }

    /**
     * Runs one install to its end; null on success, else Android's reason.
     *
     * The APK's session is the only child of a parent session. For a lone session of the device owner Android
     * posts "Updated by your admin" at each install (kuhy, 2026-12-27: "i dont want to see those notifications"),
     * on a channel that cannot be turned off. It names the committed session's package there; a parent has none,
     * so nothing is posted, and a child reports nothing itself.
     */
    private fun commit(ctx: Context, file: File, pkg: String): String? {
        val installer = ctx.packageManager.packageInstaller
        val full = PackageInstaller.SessionParams.MODE_FULL_INSTALL
        val parent = installer.createSession(PackageInstaller.SessionParams(full).apply { setMultiPackage() })
        var child: Int? = null
        val action = "${ctx.packageName}.STORE_INSTALL.$parent"
        val results = ArrayBlockingQueue<Intent>(4)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                results.offer(intent)
            }
        }
        ctx.registerReceiver(receiver, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED)
        var done = false
        try {
            val params = PackageInstaller.SessionParams(full)
            params.setAppPackageName(pkg)
            params.setSize(file.length())
            val id = installer.createSession(params)
            child = id
            installer.openSession(id).use { session ->
                session.openWrite("base.apk", 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
            }
            installer.openSession(parent).use { session ->
                session.addChildSessionId(id)
                val intent = Intent(action).setPackage(ctx.packageName)
                val flags = PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_MUTABLE
                session.commit(PendingIntent.getBroadcast(ctx, parent, intent, flags).intentSender)
            }
            val r = results.poll(TIMEOUT_S, TimeUnit.SECONDS) ?: return "Android did not answer"
            val status = r.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
            done = status == PackageInstaller.STATUS_SUCCESS
            return if (done) null else r.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "status $status"
        } finally {
            ctx.unregisterReceiver(receiver)
            if (!done) {
                // The parent takes its child along; a child that never joined it goes by itself.
                runCatching { installer.abandonSession(parent) }
                child?.let { runCatching { installer.abandonSession(it) } }
            }
        }
    }

    private fun answer(ok: Boolean, message: String?) = Bundle().apply {
        putBoolean("ok", ok)
        putString("message", message)
    }

    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0

    internal companion object {
        const val TAG = "FocusStoreInstall"
        const val STORE = "com.kuhy.app_store"
        const val CLAUDE = "com.kuhy.claude_phone"
        const val TIMEOUT_S = 120L

        fun <T> mayInstall(theirs: Set<T>?, ours: Set<T>?): Boolean = !ours.isNullOrEmpty() && theirs == ours

        fun mayReplace(itself: String?, pkg: String): Boolean = itself == null || pkg == itself
    }
}
