package com.kuhy.focus_owner

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import io.flutter.FlutterInjector
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.embedding.engine.dart.DartExecutor
import io.flutter.plugin.common.MethodChannel
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** The phone link's key, or why there is none ([reason]). */
internal class LinkKey(val key: String?, val reason: String) {
    companion object {
        const val CHANNEL = "com.kuhy.focus_owner/link_key"
        private const val ENTRYPOINT = "linkKeyMain"
        private const val TIMEOUT_S = 60L

        /**
         * Fetched by a short headless engine, because Dart holds the Google session
         * (lib/sync/link_key.dart). Blocks until it has answered: not on the main thread.
         */
        fun read(context: Context): LinkKey {
            val answer = LinkedBlockingQueue<LinkKey>(1)
            val main = Handler(Looper.getMainLooper())
            var engine: FlutterEngine? = null
            main.post {
                try {
                    val created = FlutterEngine(context.applicationContext)
                    engine = created
                    MethodChannel(created.dartExecutor.binaryMessenger, CHANNEL).setMethodCallHandler { call, result ->
                        val text = call.arguments as? String
                        answer.offer(if (call.method == "key") LinkKey(text, "") else LinkKey(null, text.orEmpty()))
                        result.success(null)
                    }
                    val bundle = FlutterInjector.instance().flutterLoader().findAppBundlePath()
                    created.dartExecutor.executeDartEntrypoint(DartExecutor.DartEntrypoint(bundle, ENTRYPOINT))
                } catch (e: RuntimeException) {
                    Log.w(FocusDeviceAdminReceiver.TAG, "link key: engine failed", e)
                    answer.offer(LinkKey(null, "$e"))
                }
            }
            val found = answer.poll(TIMEOUT_S, TimeUnit.SECONDS) ?: LinkKey(null, "the key engine gave no answer")
            main.post { engine?.destroy() }
            return found
        }
    }
}
