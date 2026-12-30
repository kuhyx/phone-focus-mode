package com.kuhy.focus_owner

import android.content.Intent
import android.provider.Settings
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel

class MainActivity : FlutterActivity() {

    /** For channel calls that block; the platform thread must stay free. */
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor()

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        val bridge = DevicePolicyBridge(applicationContext)
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, CHANNEL)
            .setMethodCallHandler { call, result ->
                when (call.method) {
                    // It writes files and settings, so not on the platform thread.
                    in UsbChannel.METHODS -> worker.execute {
                        val answer = runCatching { UsbChannel.answer(applicationContext, call) }
                        if (!isDestroyed && !isFinishing) {
                            runOnUiThread {
                                answer.onSuccess(result::success)
                                    .onFailure { result.error("usb", it.message, null) }
                            }
                        }
                    }
                    "status" -> result.success(bridge.status())
                    // Off the platform thread: setting home now waits for a
                    // genuinely fresh fix (up to ACQUIRE_TIMEOUT_MS), and
                    // blocking the main thread for that long is an ANR on the
                    // one button that provisions the geofence.
                    "setHomeToCurrentLocation" -> worker.execute {
                        val outcome = runCatching {
                            EnforcementRunner(applicationContext).setHomeToCurrentLocation()
                        }.getOrElse { it.message ?: it::class.java.simpleName }
                        // The work outlives a shutdown() (it only stops new
                        // submissions), so the activity can be gone by now.
                        // Replying to a dead activity's channel throws, and
                        // the home write has already happened either way.
                        if (!isDestroyed && !isFinishing) {
                            runOnUiThread { result.success(outcome) }
                        }
                    }
                    "hasHomeLocation" ->
                        result.success(
                            EnforcementRunner(applicationContext).hasHomeLocation(),
                        )
                    // One way only: nothing the screen can call loosens the lock.
                    "lockVpnConfig" -> result.success(bridge.setVpnConfigBlocked(true))
                    // Android gives the role back only while no account is on the phone; see README "Lost role".
                    "openAccounts" -> result.success(
                        runCatching { startActivity(Intent(Settings.ACTION_SYNC_SETTINGS)) }.isSuccess,
                    )
                    "isApplicationHidden" -> {
                        val pkg = call.argument<String>("package")
                        if (pkg == null) {
                            result.error("bad_args", "package required", null)
                        } else {
                            result.success(bridge.isApplicationHidden(pkg))
                        }
                    }
                    "runEnforcementNow" -> {
                        // Also the only way to arm the schedule on a device
                        // that has not rebooted since install: the service
                        // schedules the next run at the end of each pass.
                        val freshFix = call.argument<Boolean>("freshFix") ?: false
                        EnforcementService.start(applicationContext, freshFix)
                        result.success(true)
                    }
                    // Returned as raw JSON strings rather than platform maps:
                    // the channel codec stays trivial and the Dart side owns
                    // one well-defined parse, so the record format and the UI
                    // can be versioned together.
                    "readEnforcementLog" -> {
                        val limit = call.argument<Int>("limit") ?: 200
                        result.success(
                            EnforcementLog(applicationContext).readRecent(limit),
                        )
                    }
                    else -> result.notImplemented()
                }
            }
    }

    companion object {
        private const val CHANNEL = "com.kuhy.focus_owner/device_policy"
    }
}
