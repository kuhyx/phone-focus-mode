package com.kuhy.focus_owner

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import java.time.LocalDate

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
                SETUP_USB -> setUpUsb(context, intent)
                else -> Log.w(FocusDeviceAdminReceiver.TAG, "adb: unexpected ${intent.action}")
            }
        }.onFailure { Log.w(FocusDeviceAdminReceiver.TAG, "adb: ${intent.action} refused", it) }
    }

    private fun setUpUsb(context: Context, intent: Intent) {
        val from = LocalDate.parse(intent.getStringExtra("from") ?: "2027-02-09")
        val done = UsbTether.setUp(context.applicationContext, from)
        Log.w(FocusDeviceAdminReceiver.TAG, "adb: USB windows, switch from $from: ${if (done) "set up" else "there already"}")
    }

    companion object {
        /** `adb shell am broadcast -n com.kuhy.focus_owner/.AdbReceiver -a <action>` */
        const val RUN = "com.kuhy.focus_owner.action.RUN"

        /** Home becomes the place where the phone is now. */
        const val MOVE_HOME = "com.kuhy.focus_owner.action.MOVE_HOME"

        /** Makes the two USB windows of [UsbWindows], unless there are any; `--es from 2027-02-09` is the switch date. */
        const val SETUP_USB = "com.kuhy.focus_owner.action.SETUP_USB"
    }
}
