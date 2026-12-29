package com.kuhy.focus_owner

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.provider.Settings
import android.util.Log
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * Whether something listens on the phone's own [port].
 *
 * Linux may give [socket] the very port it dials, and it then connects to itself: with no listener at all,
 * a scan of all these ports found one that way nearly each time.
 */
internal fun answers(port: Int, socket: Socket = Socket()): Boolean = runCatching {
    socket.use {
        it.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 200)
        it.localPort != port
    }
}.getOrDefault(false)

/**
 * Android's wireless debugging, through which the PC opens adb's own port again after a reboot.
 *
 * Android starts it on a Wi-Fi network only, never on mobile data alone, and the phone's own hotspot does
 * not count (read in Android 17's AdbDebuggingManager and adbd). Any Wi-Fi will do, another phone's
 * hotspot too: once adb's port is open it stays open on mobile data until the next reboot.
 */
internal class WirelessAdb(private val context: Context) {
    /** Where Android asked kuhy and no port came: the Wi-Fi's name, and each connection to it. */
    private val asked = mutableMapOf<String, Set<Network>>()

    /**
     * Switches it on and says which ports answer; `away` when Android would not start it.
     *
     * On a Wi-Fi it does not know, Android asks kuhy first. His "no" tells the app nothing, and while the
     * switch is on Android asks again each time the phone joins such a Wi-Fi. So it is off without Wi-Fi,
     * and after [ASKS] connections in vain a Wi-Fi is left alone until the app starts again.
     */
    @Synchronized
    @Suppress("DEPRECATION") // connectionInfo is the only synchronous read of the name.
    fun answer(): String {
        val wifi = wifi()
        val name = context.getSystemService(WifiManager::class.java).connectionInfo.ssid
        val before = asked[name].orEmpty()
        if (wifi == null || (before - wifi).size >= ASKS) {
            if (asked.isNotEmpty()) switch(false)
            return "away"
        }
        val ports = ports()
        if (ports.isEmpty()) asked[name] = before + wifi else asked -= name
        return ports.joinToString(" ", "ports ")
    }

    /** The Wi-Fi network the phone has joined, or null. The app's own VPN over it does not count. */
    @Suppress("DEPRECATION")
    private fun wifi(): Network? {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        return connectivity.allNetworks.firstOrNull { network ->
            connectivity.getNetworkCapabilities(network)?.run {
                hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                    hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            } == true
        }
    }

    private fun ports(): List<Int> {
        if (!switch(true)) return emptyList()
        Thread.sleep(START_MS)
        val scan = Executors.newFixedThreadPool(SCANNERS)
        try {
            return PhoneLinkProtocol.WIRELESS_PORTS
                .map { port -> scan.submit(Callable { port.takeIf { answers(it) } }) }
                .mapNotNull { it.get() }
        } finally {
            scan.shutdown()
        }
    }

    /** By the owner's role, else by WRITE_SECURE_SETTINGS: without the role the PC must still get back in after a reboot. */
    fun switch(on: Boolean): Boolean = runCatching {
        val value = if (on) "1" else "0"
        runCatching {
            context.getSystemService(DevicePolicyManager::class.java).setGlobalSetting(
                ComponentName(context, FocusDeviceAdminReceiver::class.java), SETTING, value,
            )
        }.recoverCatching { check(Settings.Global.putInt(context.contentResolver, SETTING, value.toInt())) }.getOrThrow()
    }.onFailure { Log.w(TAG, "phone link: wireless debugging refused", it) }.isSuccess

    private companion object {
        const val TAG = FocusDeviceAdminReceiver.TAG
        const val SETTING = "adb_wifi_enabled"
        const val ASKS = 3
        const val SCANNERS = 32
        const val START_MS = 3_000L
    }
}
