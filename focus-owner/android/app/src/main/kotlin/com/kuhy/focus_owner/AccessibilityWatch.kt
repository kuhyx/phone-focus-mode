package com.kuhy.focus_owner

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.HandlerThread
import android.provider.Settings

/**
 * Calls [AppGuard.denyAccessibility] the moment the list of accessibility services changes: a pass may be 15 minutes
 * away, and a bank app looks when it opens. It lives in [DnsFilterVpnService], the one part that always runs.
 *
 * Its own write calls it once more; that call finds nothing to cut, so it ends there.
 */
internal class AccessibilityWatch(private val context: Context, private val guard: AppGuard) {
    private val thread = HandlerThread("accessibility-watch").apply { start() }
    private val observer = object : ContentObserver(Handler(thread.looper)) {
        override fun onChange(selfChange: Boolean) {
            guard.denyAccessibility()
        }
    }

    init {
        val list = Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        context.contentResolver.registerContentObserver(list, false, observer)
    }

    fun stop() {
        context.contentResolver.unregisterContentObserver(observer)
        thread.quitSafely()
    }
}
