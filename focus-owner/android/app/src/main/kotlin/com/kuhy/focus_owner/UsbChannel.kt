package com.kuhy.focus_owner

import android.content.Context
import io.flutter.plugin.common.MethodCall
import java.time.LocalDate

/**
 * What the screen may ask about the USB windows. [UsbWindows] decides what is allowed, so nothing here can reopen or
 * lengthen one, and without a readable state there is nothing to start: only [AdbReceiver] can make one.
 */
internal object UsbChannel {
    val METHODS = setOf("usbState", "usbStart", "usbEnd", "usbMove", "usbHours")

    fun answer(context: Context, call: MethodCall): Any? = when (call.method) {
        "usbState" -> state(context)
        "usbStart" -> {
            val kind = UsbKind.valueOf(call.argument<String>("kind")!!)
            UsbTether.change(context) { now, zone -> start(kind, now, zone) }
        }
        "usbEnd" -> UsbTether.change(context) { _, _ -> end() }
        "usbMove" -> {
            val to = LocalDate.parse(call.argument<String>("to")!!)
            UsbTether.change(context) { _, _ -> moveSwitch(to) }
        }
        "usbHours" -> {
            val from = call.argument<Int>("from")
            val to = call.argument<Int>("to")
            val hours = if (from == null || to == null) null else UsbHours(from, to)
            UsbTether.change(context) { _, _ -> setHours(hours) }
        }
        else -> error("not a USB call: ${call.method}")
    }

    private fun state(context: Context): Map<String, Any>? {
        val now = UsbTether.check(context)
        val windows = now.windows ?: return null
        return buildMap {
            put("from", windows.switchFrom.toString())
            put("due", UsbTether.switchDue(context, windows))
            put("open", now.open)
            put("testUsed", UsbKind.TEST in windows.used)
            put("switchUsed", UsbKind.SWITCH in windows.used)
            windows.hours?.let {
                put("hoursFrom", it.from)
                put("hoursTo", it.to)
            }
            windows.run?.let {
                put("running", it.kind.name)
                put("leftMs", it.leftMs)
            }
        }
    }
}
