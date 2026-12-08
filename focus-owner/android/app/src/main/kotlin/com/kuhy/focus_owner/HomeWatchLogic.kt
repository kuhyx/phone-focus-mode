package com.kuhy.focus_owner

/**
 * The pure half of [HomeWatchService]: how often to look, and when an
 * arrival is worth an enforcement pass. Kept free of Android so it is
 * unit-testable.
 */
internal object HomeWatchLogic {

    /**
     * Fastest approach the cadence is sized for (~145 km/h). The interval is
     * the time it would take to reach the fence edge at this speed, so no
     * realistic arrival can cross the edge between two fixes taken far apart.
     */
    const val APPROACH_SPEED_M_PER_S = 40.0

    /**
     * Allowed intervals, fastest first. 5 s at the edge is what makes
     * "home within 10 s" hold: one fix interval plus a pass of a few seconds.
     * Bucketed so a moving phone re-registers its request only when it
     * crosses a band, not on every fix.
     */
    val INTERVALS_MS = listOf(5_000L, 15_000L, 30_000L, 60_000L, 120_000L, 300_000L)

    /** A pass that disagreed with the watcher is not retried every fix. */
    const val TRIGGER_DEBOUNCE_MS = 15_000L

    /**
     * The fix interval for a phone [distanceM] from home.
     *
     * The fix's own error is subtracted, since the phone may be that much
     * closer than it reads. No fix yet means "could be at the door": fastest.
     */
    fun intervalMs(distanceM: Double?, accuracyM: Double?, radiusM: Double): Long {
        if (distanceM == null) return INTERVALS_MS.first()
        val gapM = distanceM - radiusM - (accuracyM ?: 0.0)
        val budgetMs = gapM / APPROACH_SPEED_M_PER_S * 1000.0
        return INTERVALS_MS.lastOrNull { it <= budgetMs } ?: INTERVALS_MS.first()
    }

    /**
     * Whether to start a pass now: the watcher sees home, the last pass did
     * not, and the last trigger was not moments ago.
     *
     * Entry only. Leaving home still waits for the regular cadence -- this
     * watcher exists to apply the home lock fast, not to lift it fast.
     */
    fun shouldTrigger(
        atHome: Boolean,
        lastPassInside: Boolean,
        nowMs: Long,
        lastTriggerMs: Long,
    ): Boolean = atHome && !lastPassInside && nowMs - lastTriggerMs >= TRIGGER_DEBOUNCE_MS

    /** The fence test a pass will apply to someone not yet inside: no hysteresis. */
    fun insideFence(distanceM: Double, radiusM: Double): Boolean = distanceM <= radiusM
}
