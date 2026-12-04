package com.kuhy.focus_owner

/**
 * The pure half of [VpnRouteHealer]: classifying one look at the VPN and
 * deciding whether to heal. No Android types, so it is unit-tested directly.
 */
internal enum class ProbeResult { OK, DENIED, OTHER_FAILURE }

/**
 * EACCES on connect is the lockdown `prohibit` rule (the routing fault), not a
 * slow network. EPERM is deliberately NOT a denial: that is Android's own
 * firewall chains (doze, data saver, background restriction) blocking this
 * app, and bouncing the VPN would not fix it, only churn it every gap.
 */
internal fun classifyProbeFailure(error: Throwable?): ProbeResult {
    if (error == null) return ProbeResult.OK
    var e: Throwable? = error
    while (e != null) {
        val msg = e.message.orEmpty()
        if ("EACCES" in msg || "Permission denied" in msg) {
            return ProbeResult.DENIED
        }
        e = e.cause
    }
    return ProbeResult.OTHER_FAILURE
}

internal enum class VpnFault {
    NONE,

    /** Connected VPN, but the kernel denies every connect (stale routes). */
    DEAD_ROUTES,

    /** Routes fine, phone's own network fine, nothing comes back through the VPN. */
    HUNG_TUNNEL,
}

/**
 * One look at a connected VPN.
 *
 * @property routeProbe raw-IP connect: DENIED is the dead-routes signature.
 * @property endToEnd an HTTPS 204 fetched through the VPN; null when not
 *   measured (screen off, doze, this app's network blocked by Android).
 * @property underlyingValidated Android itself validated a non-VPN network,
 *   so a failure through the VPN is the VPN's, not "no internet anywhere".
 */
internal data class VpnSample(
    val routeProbe: ProbeResult,
    val endToEnd: Boolean?,
    val underlyingValidated: Boolean,
)

/**
 * [endToEndProven]: the end-to-end fetch has worked through this VPN
 * recently. Without it a failing fetch may just be the VPN app's own rules
 * blocking this app or the probe host, which a bounce never fixes.
 */
internal fun diagnose(sample: VpnSample, endToEndProven: Boolean): VpnFault = when {
    sample.routeProbe == ProbeResult.DENIED -> VpnFault.DEAD_ROUTES
    sample.endToEnd == false && sample.underlyingValidated && endToEndProven -> VpnFault.HUNG_TUNNEL
    else -> VpnFault.NONE
}

/** Heals that did not fix it back off; a healthy check resets the streak. */
internal val HEAL_GAPS_MS: List<Long> = listOf(2L, 10L, 30L, 120L).map { it * 60 * 1000 }

internal fun healGapMs(failedStreak: Int): Long =
    HEAL_GAPS_MS[failedStreak.coerceIn(0, HEAL_GAPS_MS.size - 1)]

/**
 * A hung tunnel the bounce did not fix this many times is likely the network
 * (e.g. it blocks the VPN's encrypted DNS), not the VPN: stop until it clears.
 * Dead routes keep retrying at the longest gap -- there a bounce is the fix.
 */
internal const val MAX_HUNG_HEALS = 3

/** Heal only a fault seen twice in a row, outside the backoff gap. */
internal fun shouldHeal(
    first: VpnFault,
    second: VpnFault,
    msSinceLastHeal: Long,
    failedStreak: Int,
): Boolean {
    if (first == VpnFault.NONE || second == VpnFault.NONE) return false
    val hungOnly = first == VpnFault.HUNG_TUNNEL && second == VpnFault.HUNG_TUNNEL
    if (hungOnly && failedStreak >= MAX_HUNG_HEALS) return false
    return msSinceLastHeal >= healGapMs(failedStreak)
}
