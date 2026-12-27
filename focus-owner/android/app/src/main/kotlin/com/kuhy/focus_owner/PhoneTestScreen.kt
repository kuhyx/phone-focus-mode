package com.kuhy.focus_owner

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.TargetApi
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.io.ByteArrayOutputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * The eyes and hands of [PhoneTest]. An accessibility service is the only way to them without adb.
 *
 * Banks refuse to work beside one, and it can read every screen. So it is on only while a test runs: it
 * switches itself off [IDLE_MS] after the last order, also when it comes back after a restart. A notice
 * shows meanwhile, and it works only on an unlocked phone with one of kuhy's own apps in front.
 */
@TargetApi(Build.VERSION_CODES.TIRAMISU)
internal class PhoneTestScreen : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private val rest = Runnable { disableSelf() }

    override fun onServiceConnected() {
        // Android refreshes the cache by events, which this does not hear: tree() told of an older screen.
        setCacheEnabled(false)
        used()
        val notices = getSystemService(NotificationManager::class.java)
        notices.createNotificationChannel(
            NotificationChannel(CHANNEL, "Phone test", NotificationManager.IMPORTANCE_LOW),
        )
        val notice = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("Claude is testing an app on this phone")
            .setOngoing(true)
            .build()
        notices.notify(NOTICE, notice)
        current = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (current === this) current = null
        main.removeCallbacks(rest)
        getSystemService(NotificationManager::class.java).cancel(NOTICE)
        super.onDestroy()
    }

    private fun used() {
        main.removeCallbacks(rest)
        main.postDelayed(rest, IDLE_MS)
    }

    /** The front window, or a reason why this may not touch it. The app's name stays on the phone. */
    @Suppress("DEPRECATION") // The only wake lock that keeps the screen on without a window.
    private fun front(): AccessibilityNodeInfo {
        used()
        check(PhoneTest.usable(this)) { PhoneTest.LOCKED }
        getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK, "focus_owner:phone-test").acquire(AWAKE_MS)
        val root = rootInActiveWindow ?: error("no window in front yet")
        val home = packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
        check(PhoneTestProtocol.mayShow("${root.packageName}", home?.activityInfo?.packageName)) { "kuhy is in another app: launch his own app first" }
        return root
    }

    fun shot(): ByteArray {
        front()
        val done = CompletableFuture<ByteArray>()
        takeScreenshot(
            Display.DEFAULT_DISPLAY,
            Runnable::run,
            object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    val jpeg = ByteArrayOutputStream()
                    screenshot.hardwareBuffer.use { buffer ->
                        Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                            ?.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, jpeg)
                    }
                    done.complete(jpeg.toByteArray())
                }

                override fun onFailure(errorCode: Int) {
                    done.completeExceptionally(IllegalStateException("no screenshot: Android's error $errorCode"))
                }
            },
        )
        return done.get(ANSWER_S, TimeUnit.SECONDS)
    }

    fun tree(): String = buildString { describe(front(), 0) }

    private fun StringBuilder.describe(node: AccessibilityNodeInfo, depth: Int) {
        val at = Rect().also(node::getBoundsInScreen)
        val words = listOfNotNull(
            node.text ?: node.contentDescription,
            node.hintText?.let { "hint: $it" },
        ).map { "\"${it.toString().replace("\n", " ")}\"" }
        val marks = listOfNotNull(
            "tap".takeIf { node.isClickable },
            "scroll".takeIf { node.isScrollable },
            "field".takeIf { node.isEditable },
            "focus".takeIf { node.isFocused },
            "selected".takeIf { node.isSelected },
            "off".takeIf { !node.isEnabled },
        )
        // A box that says and does nothing is only noise on a paid network.
        if (words.isNotEmpty() || marks.isNotEmpty()) {
            val kind = "${node.className}".substringAfterLast('.')
            append(" ".repeat(depth)).append((listOf(kind) + words + marks).joinToString(" "))
            append(" @${at.centerX()},${at.centerY()} ${at.width()}x${at.height()}\n")
        }
        for (i in 0 until node.childCount) node.getChild(i)?.let { describe(it, depth + 1) }
    }

    /** A tap, or a swipe when it ends elsewhere. */
    fun stroke(x: Int, y: Int, toX: Int = x, toY: Int = y, ms: Long = TAP_MS): String {
        front()
        val path = Path().apply {
            moveTo(x.toFloat(), y.toFloat())
            lineTo(toX.toFloat(), toY.toFloat())
        }
        val done = CompletableFuture<Boolean>()
        val sent = dispatchGesture(
            GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build(),
            object : GestureResultCallback() {
                override fun onCompleted(gesture: GestureDescription?) {
                    done.complete(true)
                }

                override fun onCancelled(gesture: GestureDescription?) {
                    done.complete(false)
                }
            },
            main,
        )
        check(sent && done.get(ANSWER_S, TimeUnit.SECONDS)) { "Android dropped the touch" }
        return "touched $x,$y"
    }

    fun key(name: String): String {
        front()
        val action = when (name) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents" -> GLOBAL_ACTION_RECENTS
            else -> GLOBAL_ACTION_NOTIFICATIONS
        }
        check(performGlobalAction(action)) { "Android refused $name" }
        return "pressed $name"
    }

    fun type(text: String): String {
        val field = field(front()) ?: error("no text field has the focus")
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        check(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) { "the field refused the text" }
        return "typed ${text.length} characters"
    }

    /** By hand: Flutter answers findFocus only after its field has told of the focus. */
    private fun field(node: AccessibilityNodeInfo): AccessibilityNodeInfo? =
        if (node.isEditable && node.isFocused) node
        else (0 until node.childCount).firstNotNullOfOrNull { i -> node.getChild(i)?.let(::field) }

    companion object {
        private const val CHANNEL = "phone_test"
        private const val NOTICE = 3
        private const val IDLE_MS = 120_000L
        private const val AWAKE_MS = 60_000L
        private const val TAP_MS = 60L
        private const val ANSWER_S = 10L
        private const val JPEG_QUALITY = 80
        private const val SETTLE_MS = 500L
        private val NEEDED = listOf(
            Manifest.permission.DUMP,
            Manifest.permission.PACKAGE_USAGE_STATS,
            Manifest.permission.WRITE_SECURE_SETTINGS,
        )

        @Volatile private var current: PhoneTestScreen? = null

        /** What only adb can give this app, once; it stays through restarts and updates. */
        fun missing(context: Context): List<String> = NEEDED
            .filter { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
            .map { it.substringAfterLast('.') }

        /** The running service; switches it on when it is off. Other services in that setting stay. */
        @Synchronized
        fun on(context: Context): PhoneTestScreen {
            current?.let { return it }
            check(PhoneTest.usable(context)) { PhoneTest.LOCKED }
            val missing = missing(context)
            check(missing.isEmpty()) { "adb must still grant: ${missing.joinToString()}" }
            val me = ComponentName(context, PhoneTestScreen::class.java)
            val key = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            // Android writes some names in the short form, so names are compared, not text.
            val enabled = Settings.Secure.getString(context.contentResolver, key).orEmpty()
                .split(":").mapNotNull(ComponentName::unflattenFromString)
            fun list(services: List<ComponentName>) = Settings.Secure.putString(
                context.contentResolver, key, services.joinToString(":", transform = ComponentName::flattenToString),
            )
            if (me in enabled) {
                // Listed but not running: Android starts one that crashed only when it is listed anew.
                list(enabled - me)
                Thread.sleep(SETTLE_MS)
            }
            list(enabled - me + me)
            Settings.Secure.putInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            repeat((ANSWER_S * 1000 / SETTLE_MS).toInt()) {
                Thread.sleep(SETTLE_MS)
                // An app describes its screen only after it has seen the service.
                current?.let { return it.also { Thread.sleep(SETTLE_MS) } }
            }
            error("Android did not start the screen part")
        }
    }
}
