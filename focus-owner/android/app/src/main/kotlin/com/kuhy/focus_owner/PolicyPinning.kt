package com.kuhy.focus_owner

import android.util.Log

/**
 * Re-pins the network-lockdown and self-uninstall-block policy onto the
 * device every pass.
 *
 * Split out of [EnforcementRunner.apply] to keep that file under the 250-line
 * cap. Called with the freshly-loaded [policy] (which may be null if it
 * failed to load -- the VPN/DNS pins are skipped in that case, but the
 * self-uninstall-block re-assertion still runs since it depends only on
 * [decision], not on the policy).
 */
internal fun pinPolicyToDevice(
    policy: FocusPolicy?,
    decision: EnforcementDecision,
    bridge: DevicePolicyBridge,
) {
    // Re-pinned every pass, unconditionally rather than tracking the
    // decision: the network filter is the layer that reaches youtube.com
    // in Firefox, in a webview, and in clients nobody has enumerated, so
    // it must not lift when the geofence says AWAY. DISALLOW_CONFIG_VPN is
    // deliberately NOT applied here -- it is a separate, later step, so a
    // misconfigured VPN stays repairable from the device.
    policy?.alwaysOnVpnPackage?.let { vpn ->
        bridge.setAlwaysOnVpn(vpn, lockdown = policy.vpnLockdown)?.let { failure ->
            Log.w(FocusDeviceAdminReceiver.TAG, "always-on VPN not pinned: $failure")
        }
        // The pin can hold while the VPN carries nothing (2026-12-04: the
        // whole phone offline for hours). Checked every pass, and every
        // minute the phone is awake via the alarm (re)armed here.
        VpnCheckAlarm.arm(bridge.appContext)
        Log.i(FocusDeviceAdminReceiver.TAG, "vpn check: ${VpnRouteHealer(bridge.appContext).checkAndHeal(bridge)}")
    }

    // Measured hole: `pm uninstall --user 0` removed the VPN provider while
    // it was pinned, taking the network filter with it and leaving the pin
    // aimed at a package that no longer existed. The policy's own
    // uninstall_blocked_packages (kuhy's running workout app) are pinned the
    // same way, every pass, whatever the geofence says.
    for (pkg in uninstallBlockTargets(policy)) {
        bridge.setPackageUninstallBlocked(pkg, true)
    }

    // The enforcement apps (2026-11-22): a launcher "Pause app" silenced
    // WakeAlarm mid-ring twice. Every pass re-pins them and lifts any
    // suspension that got through anyway.
    val lifted = pinEnforcementApps(policy, bridge.appGuard, hiding = decision.packagesToHide)
    if (lifted.isNotEmpty()) Log.w(FocusDeviceAdminReceiver.TAG, "lifted suspension of $lifted")

    val cameraPins = pinCamera(policy, bridge.cameraDefaults)
    if (cameraPins.isNotEmpty()) Log.i(FocusDeviceAdminReceiver.TAG, "camera pinned for $cameraPins")

    // Pinned every pass like the VPN, so it must not depend on anyone
    // remembering to set it. DISALLOW_CONFIG_PRIVATE_DNS is applied
    // separately, only once the host is confirmed answering.
    policy?.privateDnsHost?.let { host ->
        bridge.setPrivateDns(host)?.let { failure ->
            Log.w(FocusDeviceAdminReceiver.TAG, "private DNS not pinned: $failure")
        }
    }

    // With the DNS filter pinned and no Private DNS host, a user-set Private
    // DNS hostname is the one way to skip the filter: DNS-over-TLS goes
    // straight out of the underlying network. The mode stays as it is
    // (opportunistic falls back to the VPN's plain DNS); only changing it is
    // blocked.
    if (policy != null) bridge.setPrivateDnsConfigBlocked(blocksPrivateDnsConfig(policy))

    // Re-asserted every pass rather than set once at provisioning time, so
    // the protection self-heals: `adb uninstall` while enforcing is the one
    // route that strands device ownership with no holder, and a factory
    // reset is then the only exit. Tracking the decision means going away
    // from home lifts it, which keeps the app removable in exactly the
    // state where enforcement is already off.
    bridge.setSelfUninstallBlocked(decision.isEnforcing)

    // Hotspot off at home (2026-12-14): a laptop booted from a USB stick on
    // the hotspot got around every filter here, because tethered traffic
    // skips the VPN and Private DNS. Home Wi-Fi is filtered by the LAN
    // blocker, so this closes the one unfiltered route at home.
    bridge.setTetheringBlocked(decision.blocksTethering)
}

private const val OWN_PACKAGE = "com.kuhy.focus_owner"

/** Every package the device owner pins against uninstall: listed ones plus the VPN provider. */
internal fun uninstallBlockTargets(policy: FocusPolicy?): Set<String> {
    if (policy == null) return emptySet()
    // Never this app: its uninstall block follows the decision (self-uninstall).
    return policy.uninstallBlockedPackages +
        listOfNotNull(policy.alwaysOnVpnPackage).filter { it != OWN_PACKAGE }
}

/** True when the DNS filter is the pinned VPN and no Private DNS host is pinned beside it. */
internal fun blocksPrivateDnsConfig(policy: FocusPolicy?): Boolean =
    policy != null && !policy.alwaysOnVpnPackage.isNullOrEmpty() && policy.privateDnsHost.isNullOrEmpty()

/** The packages actually changed by [applyVisibilitySweep], named not counted. */
internal data class VisibilitySweepResult(
    val hiddenNow: List<String>,
    val restoredNow: List<String>,
)

/**
 * Applies the decision's show/hide deltas to the device.
 *
 * Split out of [EnforcementRunner.apply] to keep that file under the 250-line
 * cap. Show is applied before hide by the caller's ordering of these two
 * loops -- if a pass is interrupted part-way, the half that has run is the
 * half that restores access rather than the half that removes it.
 */
internal fun applyVisibilitySweep(
    decision: EnforcementDecision,
    bridge: DevicePolicyBridge,
    selfPackage: String,
): VisibilitySweepResult {
    val restoredNow = mutableListOf<String>()
    val hiddenNow = mutableListOf<String>()
    for (pkg in decision.packagesToShow) {
        if (bridge.isApplicationHidden(pkg)) {
            if (bridge.setApplicationHidden(pkg, false)) restoredNow.add(pkg)
        }
    }
    for (pkg in decision.packagesToHide) {
        // The exporter injects this package into both allowlists, so the
        // decision layer should never propose it. Kept as a belt-and-braces
        // check because it guards the unrecoverable case: hiding the
        // enforcer takes the escape hatch and the trigger with it, and a
        // policy asset rendered before that fix -- or hand-edited -- would
        // otherwise hide the app on the first enforcing pass.
        if (pkg == selfPackage) continue
        if (!bridge.isApplicationHidden(pkg)) {
            if (bridge.setApplicationHidden(pkg, true)) hiddenNow.add(pkg)
        }
    }
    return VisibilitySweepResult(hiddenNow = hiddenNow, restoredNow = restoredNow)
}
