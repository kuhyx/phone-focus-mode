package com.kuhy.focus_owner

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.util.Log

/**
 * Thin wrapper over [DevicePolicyManager] exposing only what this build needs:
 * reporting provisioning state, and applying what an enforcement pass decides.
 *
 * Nothing in this app gives up device ownership; see [FocusDeviceAdminReceiver].
 */
class DevicePolicyBridge(private val context: Context) {
    /** For helpers that need a Context outliving this bridge. */
    val appContext: Context get() = context.applicationContext

    private val dpm: DevicePolicyManager =
        context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager

    private val admin: ComponentName =
        ComponentName(context, FocusDeviceAdminReceiver::class.java)

    /** VPN-pinning and Private-DNS-pinning calls; see [DevicePolicyVpnDns]. */
    private val vpnDns: DevicePolicyVpnDns =
        DevicePolicyVpnDns(dpm, admin, isDeviceOwner = ::isDeviceOwner)

    /** Location-permission and location-services calls; see [DevicePolicyLocation]. */
    private val location: DevicePolicyLocation = DevicePolicyLocation(
        context,
        dpm,
        admin,
        isDeviceOwnerOrProfileOwner = { isDeviceOwner() || isProfileOwner() },
        isDeviceOwner = ::isDeviceOwner,
    )

    /** Uninstall-blocking calls; see [DevicePolicyUninstallGuard]. */
    private val uninstallGuard: DevicePolicyUninstallGuard =
        DevicePolicyUninstallGuard(context, dpm, admin, isDeviceOwner = ::isDeviceOwner)

    /** Enforcement-app protection; see [pinEnforcementApps]. */
    internal val appGuard: AppGuard =
        DevicePolicyAppGuard(context, dpm, admin, isDeviceOwner = ::isDeviceOwner)

    /** Default camera for other apps' requests; see [pinCamera]. */
    internal val cameraDefaults: CameraDefaults =
        DevicePolicyCamera(context, dpm, admin, isDeviceOwner = ::isDeviceOwner)

    /** Whether this package currently holds device owner. */
    fun isDeviceOwner(): Boolean = dpm.isDeviceOwnerApp(context.packageName)

    /** Whether this package is profile owner (a work profile, not the device). */
    fun isProfileOwner(): Boolean = dpm.isProfileOwnerApp(context.packageName)

    /**
     * Hides or unhides a package, the DPM equivalent of `pm disable-user`.
     *
     * This is the mechanism the whole Device Owner design rests on, and unlike
     * `pm suspend` and `pm disable-user` — both measured to be cleared by a
     * reboot on this device — it is expected to persist. That expectation is
     * the thing worth testing before a factory reset is spent on it.
     *
     * Requires device owner or profile owner; returns false when held by
     * neither, rather than throwing.
     */
    fun setApplicationHidden(packageName: String, hidden: Boolean): Boolean {
        if (!isDeviceOwner() && !isProfileOwner()) {
            Log.w(FocusDeviceAdminReceiver.TAG, "not DO/PO; cannot hide $packageName")
            return false
        }
        return runCatching {
            val applied = dpm.setApplicationHidden(admin, packageName, hidden)
            Log.i(FocusDeviceAdminReceiver.TAG, "setApplicationHidden($packageName,$hidden)=$applied")
            applied
        }.getOrElse { error ->
            Log.e(FocusDeviceAdminReceiver.TAG, "setApplicationHidden failed", error)
            false
        }
    }

    /** Self-grants the location permissions the geofence needs. See [DevicePolicyLocation.grantLocationPermissions]. */
    fun grantLocationPermissions(): Set<String> = location.grantLocationPermissions()

    /** Turns location services on, so a fix is obtainable at all. */
    fun enableLocation(): Boolean = location.enableLocation()

    /** Whether a package is currently hidden by this admin. */
    fun isApplicationHidden(packageName: String): Boolean {
        if (!isDeviceOwner() && !isProfileOwner()) return false
        return runCatching { dpm.isApplicationHidden(admin, packageName) }
            .getOrDefault(false)
    }

    /** Whether the admin component is active (a weaker state than ownership). */
    fun isAdminActive(): Boolean = dpm.isAdminActive(admin)

    /** Blocks or unblocks uninstalling this app. See [DevicePolicyUninstallGuard.setSelfUninstallBlocked]. */
    fun setSelfUninstallBlocked(blocked: Boolean): Boolean =
        uninstallGuard.setSelfUninstallBlocked(blocked)

    /** Whether uninstalling this app is currently blocked. */
    fun isSelfUninstallBlocked(): Boolean = uninstallGuard.isSelfUninstallBlocked()

    /** Blocks uninstalling an arbitrary package. See [DevicePolicyUninstallGuard.setPackageUninstallBlocked]. */
    fun setPackageUninstallBlocked(packageName: String, blocked: Boolean): Boolean =
        uninstallGuard.setPackageUninstallBlocked(packageName, blocked)

    /** Pins [vpnPackage] as the always-on VPN. See [DevicePolicyVpnDns.setAlwaysOnVpn]. */
    fun setAlwaysOnVpn(vpnPackage: String, lockdown: Boolean = false): String? =
        vpnDns.setAlwaysOnVpn(vpnPackage, lockdown)

    /** Pins Private DNS to [host]. See [DevicePolicyVpnDns.setPrivateDns]. */
    fun setPrivateDns(host: String): String? = vpnDns.setPrivateDns(host)

    /** The Private DNS host currently pinned, or null. */
    fun privateDnsHost(): String? = vpnDns.privateDnsHost()

    /** Blocks or unblocks user changes to Private DNS. */
    fun setPrivateDnsConfigBlocked(blocked: Boolean): Boolean =
        vpnDns.setPrivateDnsConfigBlocked(blocked)

    /** The package currently pinned as always-on VPN, or null. */
    fun alwaysOnVpnPackage(): String? = vpnDns.alwaysOnVpnPackage()

    /** Whether the pinned always-on VPN is in lockdown mode. */
    fun alwaysOnVpnLockdown(): Boolean = vpnDns.alwaysOnVpnLockdown()

    /** Revokes and re-pins the always-on VPN: rebuilds its routes (see [VpnRouteHealer]). */
    fun bounceAlwaysOnVpn(vpnPackage: String, lockdown: Boolean): String? =
        vpnDns.bounceAlwaysOnVpn(vpnPackage, lockdown)

    /** Prevents the user from changing VPN configuration. See [DevicePolicyVpnDns.setVpnConfigBlocked]. */
    fun setVpnConfigBlocked(blocked: Boolean): Boolean = vpnDns.setVpnConfigBlocked(blocked)

    /** Blocks or unblocks the hotspot. See [DevicePolicyVpnDns.setTetheringBlocked]. */
    fun setTetheringBlocked(blocked: Boolean): Boolean = vpnDns.setTetheringBlocked(blocked)

    /** Describes provisioning state for the UI. */
    fun status(): Map<String, Any> = mapOf(
        "packageName" to context.packageName,
        "isDeviceOwner" to isDeviceOwner(),
        "isAdminActive" to isAdminActive(),
        "sdkInt" to Build.VERSION.SDK_INT,
        "restrictionsApplied" to false,
        "uninstallBlocked" to isSelfUninstallBlocked(),
        "alwaysOnVpn" to (alwaysOnVpnPackage() ?: ""),
        // With the role the app hides the apps itself, and its passes record that.
        "blocks" to (if (isDeviceOwner()) Blocks.HOLD else StandInList.blocks(context)).name,
    )
}
