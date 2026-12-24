package com.kuhy.focus_owner

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.util.Log
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** Android's wireless debugging, through which the PC opens adb's own port again after a reboot. */
internal class WirelessAdb(private val context: Context) {
    /**
     * After a reboot adb is off; the PC gets it back through wireless debugging.
     * Only at home: Android asks kuhy to allow it on each Wi-Fi it does not know.
     */
    fun answer(): String =
        if (HomeWifi.isOnHomeWifi(context)) ports().joinToString(" ", "ports ") else "away"

    private fun ports(): List<Int> {
        if (!switch(true)) return emptyList()
        Thread.sleep(START_MS)
        val scan = Executors.newFixedThreadPool(SCANNERS)
        try {
            return PhoneLinkProtocol.WIRELESS_PORTS
                .map { port -> scan.submit(Callable { port.takeIf(::answers) }) }
                .mapNotNull { it.get() }
        } finally {
            scan.shutdown()
        }
    }

    private fun answers(port: Int): Boolean = runCatching {
        Socket().use { it.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 200) }
    }.isSuccess

    fun switch(on: Boolean): Boolean = runCatching {
        context.getSystemService(DevicePolicyManager::class.java).setGlobalSetting(
            ComponentName(context, FocusDeviceAdminReceiver::class.java),
            "adb_wifi_enabled",
            if (on) "1" else "0",
        )
    }.onFailure { Log.w(TAG, "phone link: wireless debugging refused", it) }.isSuccess

    private companion object {
        const val TAG = FocusDeviceAdminReceiver.TAG
        const val SCANNERS = 32
        const val START_MS = 3_000L
    }
}
