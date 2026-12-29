package com.kuhy.focus_owner

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Device admin component for focus mode.
 *
 * Deliberately inert: it declares the component so the app *can* be provisioned
 * as device owner, but it applies no user restrictions and hides no packages.
 *
 * Nothing in this app calls `clearDeviceOwnerApp()`, the one way out of device
 * ownership without a factory reset, and nothing may (kuhy, 2026-12-29: "no
 * unlock method"). It was a button behind one confirmation, and one tap ended
 * focus mode. `NoReleasePathTest` keeps it out.
 */
class FocusDeviceAdminReceiver : DeviceAdminReceiver() {

    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
        Log.i(TAG, "Device admin enabled")
        // The role is back: enforce now, not at the next alarm or the next time he opens the app.
        runCatching { EnforcementService.start(context.applicationContext) }
            .onFailure { Log.w(TAG, "no pass on enable", it) }
    }

    override fun onDisabled(context: Context, intent: Intent) {
        super.onDisabled(context, intent)
        Log.i(TAG, "Device admin disabled")
    }

    companion object {
        const val TAG = "FocusOwner"
    }
}
