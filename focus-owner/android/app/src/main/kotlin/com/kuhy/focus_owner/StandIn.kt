package com.kuhy.focus_owner

import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.util.Log

/**
 * What a pass wants hidden while the app has no role to hide it. phone_link/standin.sh on the phone reads it from
 * `dumpsys activity service HomeWatchService` and suspends those apps, so a lost role no longer means that all is open.
 */
internal object StandInList {
    private const val KEY = "stand_in_hide"

    fun save(context: Context, hide: Set<String>) =
        prefs(context).edit().putStringSet(KEY, hide - context.packageName).apply()

    /**
     * The lines the shell reads. `owner 1` tells it to let go; `list 0` that no pass has decided yet, so it must keep
     * what it holds and not take the missing lines for "nothing to hide". `end` proves that nothing was cut off.
     */
    fun lines(owner: Boolean, hide: Set<String>?): List<String> =
        listOf("owner ${if (owner) 1 else 0}", "list ${if (hide == null) 0 else 1}") +
            hide.orEmpty().sorted().map { "hide $it" } + "end"

    fun lines(context: Context): List<String> =
        lines(DevicePolicyBridge(context).isDeviceOwner(), prefs(context).getStringSet(KEY, null))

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
