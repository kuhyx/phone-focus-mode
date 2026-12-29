package com.kuhy.focus_owner

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.UserManager
import android.util.Log

/**
 * Restrictions that close the ways around a pass: a guest or second user has none of these rules, and a moved clock
 * ends the curfew.
 *
 * Never DISALLOW_FACTORY_RESET, DISALLOW_DEBUGGING_FEATURES or DISALLOW_SAFE_BOOT: with a broken build those are the
 * only ways to save the phone.
 */
internal fun bypassRestrictions(sdk: Int): Set<String> = buildSet {
    add(UserManager.DISALLOW_ADD_USER)
    add(UserManager.DISALLOW_CONFIG_DATE_TIME)
    if (sdk >= Build.VERSION_CODES.P) add(UserManager.DISALLOW_USER_SWITCH)
    // The constant is newer than the compile SDK may be.
    if (sdk >= 35) add("no_add_private_profile")
}

/** Adds what is missing of [bypassRestrictions], and lets the network set the clock. No-op without the role. */
internal fun pinBypasses(context: Context, bridge: DevicePolicyBridge) {
    if (!bridge.isDeviceOwner()) return
    val dpm = context.getSystemService(DevicePolicyManager::class.java)
    val admin = ComponentName(context, FocusDeviceAdminReceiver::class.java)
    val held = runCatching { dpm.getUserRestrictions(admin) }.getOrNull()
    for (key in bypassRestrictions(Build.VERSION.SDK_INT)) {
        if (held?.getBoolean(key) == true) continue
        runCatching { dpm.addUserRestriction(admin, key) }
            .onSuccess { Log.i(FocusDeviceAdminReceiver.TAG, "$key pinned") }
            .onFailure { Log.w(FocusDeviceAdminReceiver.TAG, "$key not pinned", it) }
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        runCatching {
            if (!dpm.getAutoTimeEnabled(admin)) dpm.setAutoTimeEnabled(admin, true)
            if (!dpm.getAutoTimeZoneEnabled(admin)) dpm.setAutoTimeZoneEnabled(admin, true)
        }.onFailure { Log.w(FocusDeviceAdminReceiver.TAG, "clock not pinned to the network", it) }
    }
}
