package com.kuhy.focus_owner

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * What the PC may ask of this app through adb. The manifest requires DUMP, which the shell holds and no app he installs
 * can get, so nothing on the phone itself can send these.
 *
 * There is no action that ends focus mode, and there must not be one.
 */
class AdbReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Android refuses the start until the app is on the battery whitelist; that must not crash it.
        runCatching {
            when (intent.action) {
                RUN -> EnforcementService.start(context.applicationContext)
                // The service does it: a fix takes up to 20 s and needs its location type.
                MOVE_HOME -> EnforcementService.start(context.applicationContext, freshFix = true, moveHome = true)
                // Not when the watcher is down: no answer makes the script start it again.
                STATE -> if (HomeWatchService.running) resultData = StandInList.answer(context.applicationContext)
                USB_LEASE -> UsbTether.lease(context.applicationContext, intent.getBooleanExtra("on", false))
                else -> Log.w(FocusDeviceAdminReceiver.TAG, "adb: unexpected ${intent.action}")
            }
        }.onFailure { Log.w(FocusDeviceAdminReceiver.TAG, "adb: ${intent.action} refused", it) }
    }

    companion object {
        /** `adb shell am broadcast -n com.kuhy.focus_owner/.AdbReceiver -a <action>` */
        const val RUN = "com.kuhy.focus_owner.action.RUN"

        /** The answer carries what standin.sh reads, see [StandInList.answer]. */
        const val STATE = "com.kuhy.focus_owner.action.STATE"

        /** Home becomes the place where the phone is now. */
        const val MOVE_HOME = "com.kuhy.focus_owner.action.MOVE_HOME"

        /** `--ez on true`: the PC's own internet is dead and its site blocks hold, see [UsbLease]. */
        const val USB_LEASE = "com.kuhy.focus_owner.action.USB_LEASE"
    }
}
