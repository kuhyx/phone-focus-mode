package com.kuhy.focus_owner

/**
 * USB tethering for his PC and for nothing else (kuhy, 2026-12-31: the PC opens the same sites over the phone as over
 * its own line, so it needs no time limit). phone_link/usb_uplink.py asks for it through adb while the PC's own line is
 * dead and its site blocks hold, and it asks again all the time: a PC that stops, or one without that proof, loses it.
 */
internal data class UsbLease(val boot: Int, val untilMs: Long) {

    /** What is left at [elapsedMs] since the phone's start number [boot]; the clock that can be set plays no part. */
    fun leftMs(boot: Int, elapsedMs: Long): Long =
        if (boot != this.boot) 0 else (untilMs - elapsedMs).coerceIn(0, LENGTH_MS)

    companion object {
        /** Long enough for a few lost questions, short enough that another computer gets nothing out of it. */
        const val LENGTH_MS = 2 * 60_000L
    }
}
