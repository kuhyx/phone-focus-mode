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

/**
 * The sync password from this app's own login. flutter_secure_storage holds it,
 * so a short headless engine reads it (lib/sync/link_login.dart).
 */
internal object KeystoreLogin {
    const val CHANNEL = "com.kuhy.focus_owner/link_login"
    private const val ENTRYPOINT = "linkLoginMain"
    private const val TIMEOUT_S = 60L

    /** Blocks until Dart has answered: not on the main thread. Null while signed out. */
    fun read(context: Context): String? {
        val answer = LinkedBlockingQueue<String>(1)
        val main = Handler(Looper.getMainLooper())
        var engine: FlutterEngine? = null
        main.post {
            try {
                val created = FlutterEngine(context.applicationContext)
                engine = created
                MethodChannel(created.dartExecutor.binaryMessenger, CHANNEL).setMethodCallHandler { call, result ->
                    if (call.method == "login") {
                        answer.offer((call.arguments as? String).orEmpty())
                        result.success(null)
                    } else {
                        result.notImplemented()
                    }
                }
                val bundle = FlutterInjector.instance().flutterLoader().findAppBundlePath()
                created.dartExecutor.executeDartEntrypoint(DartExecutor.DartEntrypoint(bundle, ENTRYPOINT))
            } catch (e: RuntimeException) {
                Log.w(FocusDeviceAdminReceiver.TAG, "link login: engine failed", e)
                answer.offer("")
            }
        }
        val login = answer.poll(TIMEOUT_S, TimeUnit.SECONDS)
        main.post { engine?.destroy() }
        return login?.trim()?.takeIf { it.isNotEmpty() }
    }
}
