package com.kuhy.focus_owner

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.VpnService
import android.util.Log

/**
 * Whether the apps on the hide list are really blocked. A pass without the role only plans, so this is asked from
 * Android at the moment that the screen shows it.
 */
internal enum class Blocks { HOLD, PENDING, OPEN }

/**
 * What a pass wants hidden while the app has no role to hide it. phone_link/standin.sh on the phone asks for it with
 * [AdbReceiver.STATE] and blocks those apps, so a lost role no longer means that all is open.
 */
internal object StandInList {
    private const val KEY = "stand_in_hide"
    private const val KEY_CHANGED = "stand_in_changed"

    /** The script asks for the list every 20 s and then blocks app by app. */
    internal const val PENDING_MS = 60_000L

    /** Returns what the list gained and lost. */
    fun save(context: Context, hide: Set<String>): Pair<List<String>, List<String>> {
        val wanted = hide - context.packageName
        val before = saved(context)
        val edit = prefs(context).edit().putStringSet(KEY, wanted)
        if (wanted != before) edit.putLong(KEY_CHANGED, System.currentTimeMillis())
        edit.apply()
        return (wanted - before.orEmpty()).toList() to (before.orEmpty() - wanted).toList()
    }

    fun blocks(context: Context): Blocks {
        val changedAgoMs = System.currentTimeMillis() - prefs(context).getLong(KEY_CHANGED, 0)
        return blocks(saved(context), changedAgoMs) { isOpen(context.packageManager, it) }
    }

    internal fun blocks(hide: Set<String>?, changedAgoMs: Long, isOpen: (String) -> Boolean): Blocks = when {
        hide == null -> Blocks.OPEN
        hide.none(isOpen) -> Blocks.HOLD
        changedAgoMs in 0 until PENDING_MS -> Blocks.PENDING
        else -> Blocks.OPEN
    }

    /** Suspended, switched off and hidden apps do not start; Android reports a hidden one as not installed. */
    private fun isOpen(packages: PackageManager, app: String): Boolean = try {
        val info = packages.getApplicationInfo(app, 0)
        info.enabled && info.flags and ApplicationInfo.FLAG_SUSPENDED == 0
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    /**
     * The lines the shell reads. `owner 1` tells it to let go; `list 0` that no pass has decided yet, so it must keep
     * what it holds and not take the missing lines for "nothing to hide". `remove` names an app to uninstall ([BannedApps]).
     * `usb 1` and `cut` are about tethering, see [UsbTether]. `end` proves that nothing was cut off.
     */
    fun lines(
        owner: Boolean,
        hide: Set<String>?,
        remove: List<String> = emptyList(),
        usb: Boolean = false,
        cut: List<String> = emptyList(),
    ): List<String> =
        listOf("owner ${if (owner) 1 else 0}", "list ${if (hide == null) 0 else 1}", "usb ${if (usb) 1 else 0}") +
            hide.orEmpty().sorted().map { "hide $it" } + remove.map { "remove $it" } + cut.map { "cut $it" } + "end"

    fun lines(context: Context): List<String> {
        val tether = UsbTether.check(context)
        return lines(
            DevicePolicyBridge(context).isDeviceOwner(), saved(context), BannedApps.installed(context),
            tether.open, tether.toCut,
        )
    }

    /** As one text, with each line on its own: `am broadcast` prints it between quotes, after words of its own. */
    fun answer(context: Context): String = answer(lines(context))

    internal fun answer(lines: List<String>): String = lines.joinToString("\n", prefix = "\n", postfix = "\n")

    private fun saved(context: Context): Set<String>? = prefs(context).getStringSet(KEY, null)

    private fun prefs(context: Context) =
        context.getSharedPreferences(EnforcementRunner.PREFS_NAME, Context.MODE_PRIVATE)
}

/** The part of a pass that Android allows without the role; hiding the apps is the shell's half, see [StandInList]. */
internal fun passWithoutRole(context: Context, bridge: DevicePolicyBridge) {
    bridge.appGuard.denyAccessibility()
    // Non-null means that he would have to agree first; the PC grants it (appops ACTIVATE_VPN), so never ask him here.
    runCatching {
        if (VpnService.prepare(context) == null) context.startService(Intent(context, DnsFilterVpnService::class.java))
    }.onFailure { Log.w(FocusDeviceAdminReceiver.TAG, "DNS filter not started without the role", it) }
}
