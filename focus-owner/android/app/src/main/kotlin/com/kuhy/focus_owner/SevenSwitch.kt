package com.kuhy.focus_owner

import android.content.Context
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * The day the night curfew starts at its `seven_start` (22:00) instead of its
 * normal start (22:30): the first day wake-alarm's alarm rings at 07:00 or
 * earlier (kuhy, 2026-12-13). wake-alarm sends `SEVEN_REACHED` with that ring
 * date on every arm; [LockdownSignalReceiver] hands it here.
 *
 * One-way: only the earliest date is kept, and nothing clears it, so a later
 * alarm (a free day, a reinstall) never moves the curfew back to 22:30. The
 * date logic is pure and takes `today` as a string, like [WorkdayLockdown].
 */
object SevenSwitch {
    private const val PREFS = "seven_switch"
    private const val KEY_FROM = "from"
    private const val TAG = "FocusOwnerSevenSwitch"

    /** Stores [rawFrom] when it is valid and earlier than what is stored. */
    @Synchronized
    fun record(context: Context, rawFrom: String?) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val stored = prefs.getString(KEY_FROM, null)
        val merged = merge(stored, rawFrom) ?: return
        if (merged != stored) {
            prefs.edit().putString(KEY_FROM, merged).commit()
            Log.i(TAG, "curfew seven_start from $merged (was ${stored ?: "unset"})")
        }
    }

    /** Whether the earlier start applies today. */
    fun isActive(context: Context): Boolean =
        isActive(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_FROM, null),
            today(),
        )

    /**
     * The date to keep: the earlier of [stored] and [rawFrom].
     *
     * An invalid [rawFrom] changes nothing. An invalid [stored] value is
     * replaced, so corrupt prefs cannot block the switch for good.
     */
    fun merge(stored: String?, rawFrom: String?): String? {
        val from = rawFrom?.trim()?.takeIf { WorkdayLockdown.isValidDate(it) }
        val kept = stored?.takeIf { WorkdayLockdown.isValidDate(it) }
        return when {
            from == null -> kept
            kept == null -> from
            else -> minOf(kept, from)
        }
    }

    /** Whether [from] is set and [today] is on or after it (ISO strings sort). */
    fun isActive(from: String?, today: String): Boolean =
        from != null && WorkdayLockdown.isValidDate(from) && today >= from

    private fun today(): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Calendar.getInstance().time)
}
