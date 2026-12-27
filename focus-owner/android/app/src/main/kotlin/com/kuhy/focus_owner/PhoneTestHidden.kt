package com.kuhy.focus_owner

import android.content.ContentProviderClient
import android.content.Context
import android.os.DeadObjectException
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Tests an app on a display of its own that nobody sees: kuhy's screen, his keyboard and a locked phone stay as they
 * are. The app draws itself there, read-only (`packages/hidden_screen` in foss-phone-suite), so this needs no adb.
 *
 * One app at a time. Holding [client] keeps the app's hidden process alive between two calls of the PC.
 */
internal object PhoneTestHidden {
    private const val IDLE_MIN = 10L
    private val clock = Executors.newSingleThreadScheduledExecutor()
    private var app: String? = null
    private var client: ContentProviderClient? = null
    private var end: ScheduledFuture<*>? = null

    @Synchronized
    fun ask(context: Context, order: TestOrder.Hidden): ByteArray {
        if (order.word == "start") open(context, order.app)
        val answer = pass(order)
        end?.cancel(false)
        if (order.word == "stop") close() else end = clock.schedule(::close, IDLE_MIN, TimeUnit.MINUTES)
        return answer
    }

    private fun open(context: Context, name: String) {
        if (app != name) close()
        if (client != null) return
        // Unstable: with a stable one Android would end this app too when the tested one crashes.
        client = context.contentResolver.acquireUnstableContentProviderClient("$name.hidden")
            ?: error("$name has no hidden screen: it is not installed, or older than that")
        app = name
    }

    private fun pass(order: TestOrder.Hidden): ByteArray {
        val held = client.takeIf { app == order.app } ?: error("not started: hidden ${order.app} start")
        val answer = try {
            held.call(order.word, order.rest, null)
        } catch (_: DeadObjectException) {
            drop()
            error("the app crashed: dump crashes ${order.app}")
        } ?: error("no answer")
        answer.getString("no")?.let(::error)
        return answer.getByteArray("bytes") ?: "ok\n".toByteArray()
    }

    @Synchronized
    private fun close() {
        runCatching { client?.call("stop", null, null) }
        drop()
    }

    private fun drop() {
        client?.close()
        client = null
        app = null
    }
}
