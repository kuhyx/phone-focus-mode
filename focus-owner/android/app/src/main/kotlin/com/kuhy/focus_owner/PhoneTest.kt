package com.kuhy.focus_owner

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import android.util.Log
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.concurrent.Executor

/**
 * Lets the PC test kuhy's own apps while adb is shut: Android closes adb's port at each restart and opens
 * it on a Wi-Fi only, but [PhoneLink] comes back by itself on mobile data.
 *
 * The PC proves that it holds adb's own key, then sends one order per line and gets `ok <bytes>` or
 * `no <bytes>` and that many bytes. The PC's half is `phone_link/phone_test.py`.
 */
internal class PhoneTest(private val context: Context, private val workers: Executor) {
    /** A loopback port that takes one connection and is gone. */
    fun listen(): Int {
        val door = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        door.soTimeout = COME_MS
        workers.execute {
            runCatching { door.use { it.accept() }.use(::serve) }
                .onFailure { Log.i(TAG, "phone test: ended: ${it.message}") }
        }
        return door.localPort
    }

    private fun serve(pc: Socket) {
        pc.soTimeout = IDLE_MS
        val input = pc.getInputStream().bufferedReader()
        val output = pc.getOutputStream()
        val nonce = ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
        output.write("phone-test $nonce\n".toByteArray())
        if (!PhoneTestProtocol.proves(nonce, input.readLine().orEmpty())) {
            Log.w(TAG, "phone test: not the PC's key")
            return
        }
        for (line in input.lineSequence()) {
            val said = runCatching { answer(PhoneTestProtocol.parse(line) ?: error("not an order: $line")) }
            val bytes = said.getOrElse { "${it.message ?: it.javaClass.simpleName}".toByteArray() }
            output.write("${if (said.isSuccess) "ok" else "no"} ${bytes.size}\n".toByteArray() + bytes)
        }
    }

    private fun answer(order: TestOrder): ByteArray = when (order) {
        is TestOrder.Info -> info(order.app).toByteArray()
        is TestOrder.Launch -> launch(order.app).toByteArray()
        is TestOrder.Dump -> dump(order).toByteArray()
        TestOrder.Shot -> PhoneTestScreen.on(context).shot()
        TestOrder.Tree -> PhoneTestScreen.on(context).tree().toByteArray()
        is TestOrder.Tap -> PhoneTestScreen.on(context).stroke(order.x, order.y).toByteArray()
        is TestOrder.Swipe ->
            PhoneTestScreen.on(context).stroke(order.x, order.y, order.toX, order.toY, SWIPE_MS).toByteArray()
        is TestOrder.Key -> PhoneTestScreen.on(context).key(order.name).toByteArray()
        is TestOrder.Type -> PhoneTestScreen.on(context).type(order.text).toByteArray()
        is TestOrder.Hidden -> PhoneTestHidden.ask(context, order)
    }

    private fun info(app: String): String {
        val found = runCatching { context.packageManager.getPackageInfo(app, 0) }.getOrElse { error("$app: not installed") }
        val updated = Instant.ofEpochMilli(found.lastUpdateTime).atZone(ZoneId.systemDefault())
            .toLocalDateTime().truncatedTo(ChronoUnit.SECONDS)
        val missing = PhoneTestScreen.missing(context)
        return listOf(
            "$app ${found.versionName}+${found.longVersionCode}, updated $updated",
            "Android ${Build.VERSION.RELEASE}, ${network()}, ${if (usable(context)) "unlocked" else "locked or screen off"}",
            if (missing.isEmpty()) "dumps and screen: ready" else "adb must still grant: ${missing.joinToString()}",
        ).joinToString("\n")
    }

    private fun network(): String {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION") // The only list of networks that needs no callback.
        val real = connectivity.allNetworks.mapNotNull(connectivity::getNetworkCapabilities)
            .filter { it.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) }
        return when {
            real.any { it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) } -> "Wi-Fi"
            real.any { it.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) } -> "mobile data"
            else -> "another network"
        }
    }

    /** A device owner may start an app from the background. */
    private fun launch(app: String): String {
        check(usable(context)) { LOCKED }
        val start = context.packageManager.getLaunchIntentForPackage(app) ?: error("$app: nothing to launch")
        context.startActivity(start.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "started $app"
    }

    private fun dump(order: TestOrder.Dump): String {
        val missing = PhoneTestScreen.missing(context)
        check(missing.isEmpty()) { "adb must still grant: ${missing.joinToString()}" }
        val dumpsys = ProcessBuilder(listOf("/system/bin/dumpsys", "-t", "20") + order.args)
            .redirectErrorStream(true).start()
        val text = dumpsys.inputStream.bufferedReader().use { it.readText() }
        return order.about?.let { PhoneTestProtocol.crashesOf(it, text) } ?: text
    }

    companion object {
        private const val TAG = FocusDeviceAdminReceiver.TAG
        private const val COME_MS = 15_000
        private const val IDLE_MS = 600_000
        private const val SWIPE_MS = 300L
        const val LOCKED = "the phone is locked or its screen is off: kuhy must unlock it"

        fun usable(context: Context): Boolean =
            context.getSystemService(PowerManager::class.java).isInteractive &&
                !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked
    }
}
