package com.kuhy.focus_owner

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.util.concurrent.Executors

/**
 * Debug-only, for an emulator: opens [PhoneTest]'s door and answers with its port, for `adb forward`.
 * An emulator on the real link would take the place of kuhy's phone.
 *
 * ```
 * adb root; adb shell am broadcast -f 32 -n com.kuhy.focus_owner/.DebugPhoneTest
 * ```
 */
class DebugPhoneTest : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        resultData = "${PhoneTest(context.applicationContext, workers).listen()}"
    }

    private companion object {
        val workers = Executors.newCachedThreadPool()
    }
}
