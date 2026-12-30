package com.kuhy.focus_owner

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.json.JSONObject

/**
 * The phone's clocks at one moment. Only [wallMs] can be changed by hand, so it is the last one to be asked:
 * [elapsedMs] counts from the start of the phone (sleep included), [networkMs] is the time server's, null until known.
 */
internal data class Clocks(val boot: Int, val elapsedMs: Long, val wallMs: Long, val networkMs: Long?)

/** The two exceptions there are; each opens once. */
internal enum class UsbKind(val lengthMs: Long) {
    TEST(60 * 60_000L),
    SWITCH(10 * 24 * 60 * 60_000L),
}

/** Daily hours in minutes of the day; [from] after [to] goes over midnight. */
internal data class UsbHours(val from: Int, val to: Int) {
    init {
        require(from in 0 until DAY_MIN && to in 0 until DAY_MIN && from != to) { "hours $from-$to" }
    }

    fun holds(minute: Int): Boolean = if (from < to) minute in from until to else minute >= from || minute < to

    companion object {
        const val DAY_MIN = 24 * 60
    }
}

/**
 * The window that is open now. [usedMs] of its length were gone at the last look, which [boot], [elapsedMs] and
 * [clockMs] describe; [startMs] is the time it started, and only [byNetwork] says that the time server gave both.
 */
internal data class UsbRun(
    val kind: UsbKind,
    val zone: ZoneId,
    val startMs: Long,
    val usedMs: Long,
    val boot: Int,
    val elapsedMs: Long,
    val clockMs: Long,
    val byNetwork: Boolean,
) {
    val leftMs: Long get() = (kind.lengthMs - usedMs).coerceAtLeast(0)

    /**
     * This window as of [now], or null if a restart left no way to tell how long the phone was off: the clock is behind
     * the last look and the time server has not answered yet. The caller then blocks and asks again.
     */
    fun at(now: Clocks): UsbRun? {
        val sameBoot = now.boot == boot && now.elapsedMs >= elapsedMs
        val clock = now.networkMs ?: now.wallMs
        val passed = if (sameBoot) {
            now.elapsedMs - elapsedMs
        } else {
            val off = clock - now.elapsedMs - clockMs
            if (off < -SLACK_MS && now.networkMs == null) return null
            now.elapsedMs + off.coerceAtLeast(0)
        }
        // The time server's own count, in case the wall clock was wrong while the phone was off.
        val byServer = if (byNetwork && now.networkMs != null) now.networkMs - startMs else 0
        return copy(
            usedMs = maxOf(usedMs + passed, byServer),
            boot = now.boot,
            elapsedMs = now.elapsedMs,
            // Without the time server, the clock goes on from the last look, so that a change by hand does not count.
            clockMs = now.networkMs ?: if (sameBoot) clockMs + passed else clock,
        )
    }

    /** The minute of the day, from the start and the time gone since: the phone's own clock and zone do not count. */
    fun minuteOfDay(): Int = Instant.ofEpochMilli(startMs + usedMs).atZone(zone).let { it.hour * 60 + it.minute }

    companion object {
        /** Clocks are never quite equal. */
        private const val SLACK_MS = 60_000L
    }
}

/**
 * When USB tethering is allowed at home (kuhy, 2026-12-30: his PC has only the phone while he changes the provider).
 * Pure, so that each rule has a test; [UsbTether] keeps it on the phone and carries it out.
 *
 * Whatever a change here is not allowed to do returns null.
 */
internal data class UsbWindows(
    val switchFrom: LocalDate,
    val hours: UsbHours? = null,
    val used: Set<UsbKind> = emptySet(),
    val run: UsbRun? = null,
) {
    /** The state as of [now]: a window whose time is up is closed. */
    fun at(now: Clocks): UsbWindows {
        val current = run?.at(now) ?: return this
        return copy(run = current.takeIf { it.leftMs > 0 })
    }

    /** Whether USB tethering is allowed at [now]. */
    fun open(now: Clocks): Boolean {
        val current = run?.at(now) ?: return false
        return current.leftMs > 0 && (hoursOf(current)?.holds(current.minuteOfDay()) ?: true)
    }

    /** Milliseconds until [open] can change by itself, or null without a window. */
    fun nextChangeMs(now: Clocks): Long? {
        val current = run?.at(now) ?: return null
        val hours = hoursOf(current) ?: return current.leftMs
        val minute = current.minuteOfDay()
        val toEdge = listOf(hours.from, hours.to)
            .minOf { Math.floorMod(it - minute - 1, UsbHours.DAY_MIN) + 1 }
        return minOf(current.leftMs, toEdge * 60_000L)
    }

    fun start(kind: UsbKind, now: Clocks, zone: ZoneId): UsbWindows? {
        if (at(now).run != null || kind in used) return null
        // The date decides here, so only the time server's counts: he can set the phone's own.
        if (kind == UsbKind.SWITCH && !switchDue(now, zone)) return null
        val clock = now.networkMs ?: now.wallMs
        val run = UsbRun(kind, zone, clock, 0, now.boot, now.elapsedMs, clock, byNetwork = now.networkMs != null)
        return copy(used = used + kind, run = run)
    }

    fun switchDue(now: Clocks, zone: ZoneId): Boolean = now.networkMs != null &&
        !Instant.ofEpochMilli(now.networkMs).atZone(zone).toLocalDate().isBefore(switchFrom)

    /** "nju works, block now". */
    fun end(): UsbWindows? = if (run == null) null else copy(run = null)

    fun moveSwitch(to: LocalDate): UsbWindows? =
        if (UsbKind.SWITCH in used || !to.isAfter(switchFrom)) null else copy(switchFrom = to)

    fun setHours(to: UsbHours?): UsbWindows? = if (UsbKind.SWITCH in used) null else copy(hours = to)

    private fun hoursOf(run: UsbRun) = hours.takeIf { run.kind == UsbKind.SWITCH }

    fun toJson(): String = JSONObject().apply {
        put("switchFrom", switchFrom.toString())
        hours?.let { put("hours", JSONObject().put("from", it.from).put("to", it.to)) }
        for (kind in UsbKind.entries) put(kind.name, kind in used)
        run?.let {
            put(
                "run",
                JSONObject().put("kind", it.kind.name).put("zone", it.zone.id).put("startMs", it.startMs)
                    .put("usedMs", it.usedMs).put("boot", it.boot).put("elapsedMs", it.elapsedMs)
                    .put("clockMs", it.clockMs).put("byNetwork", it.byNetwork),
            )
        }
    }.toString()

    companion object {
        /** Null for anything that is not a whole, sensible state: then nothing is allowed and nothing can be started. */
        fun parse(json: String): UsbWindows? = runCatching {
            val all = JSONObject(json)
            val used = UsbKind.entries.filterTo(mutableSetOf()) { all.getBoolean(it.name) }
            val run = all.takeIf { it.has("run") }?.getJSONObject("run")?.let {
                UsbRun(
                    UsbKind.valueOf(it.getString("kind")), ZoneId.of(it.getString("zone")), it.getLong("startMs"),
                    it.getLong("usedMs"), it.getInt("boot"), it.getLong("elapsedMs"), it.getLong("clockMs"),
                    it.getBoolean("byNetwork"),
                )
            }
            require(run == null || (run.kind in used && run.usedMs >= 0 && run.elapsedMs >= 0))
            val hours = all.takeIf { it.has("hours") }?.getJSONObject("hours")
                ?.let { UsbHours(it.getInt("from"), it.getInt("to")) }
            UsbWindows(LocalDate.parse(all.getString("switchFrom")), hours, used, run)
        }.getOrNull()
    }
}
