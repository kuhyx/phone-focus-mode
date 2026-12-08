package com.kuhy.focus_owner

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.util.Log

/**
 * The home access points, learned from passes the GPS fence already placed
 * at home, and the "am I on one now" check built on them.
 *
 * Why it exists: indoors GPS goes quiet, so the newest fix is often the one
 * taken on the walk home -- outside the fence. Being connected to the home
 * router is proof of home that does not depend on the sky. It is used only in
 * that direction (see [EnforcementInputs.onHomeWifi]).
 *
 * Keyed by BSSID (the access point's hardware address), never SSID: names
 * like "Orange_Swiatlowod_XXXX" are guessable and anyone can broadcast one,
 * which would turn a café into "home". Learned, not configured, so there is
 * nothing to set up and a router swap re-learns on the first GPS-confirmed
 * pass. Every BSSID in range sharing the connected SSID is learned at once,
 * which covers the other band and mesh nodes.
 */
internal object HomeWifi {
    private const val PREFS = "home_wifi"
    private const val KEY_BSSIDS = "bssids"

    /**
     * A fix must be at least this precise to teach anything. Matches the
     * set-home bound: indoors here fixes read ±18-100 m (measured
     * 2026-12-08), and the containment test below is the real guard.
     */
    const val LEARN_MAX_ACCURACY_M = 100.0

    /** ...and at most this old. */
    const val LEARN_MAX_AGE_MS = 2L * 60L * 1000L

    /** Bounds the store; a home has a handful of access points, not dozens. */
    const val MAX_LEARNED = 32

    /** Placeholder Android returns when the caller may not see the BSSID. */
    private val REDACTED = setOf("02:00:00:00:00:00", "00:00:00:00:00:00")

    /**
     * Whether a pass may learn the connected network as home.
     *
     * The whole error circle must sit inside the fence: a ±50 m fix 120 m out
     * could be next door, and learning the neighbour's router would mark
     * their network as home for good.
     */
    fun shouldLearn(fix: LocationFix?, distanceM: Double?, radiusM: Double): Boolean {
        val accuracy = fix?.accuracyM ?: return false
        val distance = distanceM ?: return false
        return fix.hasCoordinates &&
            fix.ageMs <= LEARN_MAX_AGE_MS &&
            accuracy <= LEARN_MAX_ACCURACY_M &&
            distance + accuracy <= radiusM
    }

    /** Lower-cased BSSID, or null when absent or redacted. */
    fun normalise(bssid: String?): String? =
        bssid?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it !in REDACTED }

    fun learned(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_BSSIDS, emptySet()).orEmpty().toSet()

    fun isHome(context: Context, bssid: String?): Boolean =
        normalise(bssid)?.let { it in learned(context) } ?: false

    /** Whether the phone is associated with a learned home access point now. */
    fun isOnHomeWifi(context: Context): Boolean = runCatching {
        isHome(context, currentBssid(context))
    }.getOrDefault(false)

    @Suppress("DEPRECATION") // connectionInfo is the only synchronous unredacted read.
    private fun currentBssid(context: Context): String? =
        context.applicationContext.getSystemService(WifiManager::class.java)
            ?.connectionInfo?.bssid

    /**
     * Learns the connected access point and its siblings. Returns how many
     * were new. Skips metered Wi-Fi: that is a phone hotspot, which travels.
     */
    @Suppress("DEPRECATION")
    fun learn(context: Context): Int = runCatching {
        if (wifiMetered(context)) return 0
        val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
            ?: return 0
        val info = wifi.connectionInfo ?: return 0
        val connected = normalise(info.bssid) ?: return 0
        val ssid = info.ssid?.removeSurrounding("\"")
        val siblings = if (ssid.isNullOrEmpty() || ssid == WifiManager.UNKNOWN_SSID) {
            emptyList()
        } else {
            wifi.scanResults.orEmpty()
                .filter { it.SSID == ssid }
                .mapNotNull { normalise(it.BSSID) }
        }
        val before = learned(context)
        val after = (before + connected + siblings).take(MAX_LEARNED).toSet()
        val added = after.size - before.size
        if (added > 0) {
            prefs(context).edit().putStringSet(KEY_BSSIDS, after).apply()
            Log.i(FocusDeviceAdminReceiver.TAG, "home wifi: learned $added access point(s)")
        }
        added
    }.getOrElse {
        Log.w(FocusDeviceAdminReceiver.TAG, "home wifi learn failed", it)
        0
    }

    private fun wifiMetered(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
        @Suppress("DEPRECATION")
        val caps = cm.allNetworks.asSequence()
            .mapNotNull { cm.getNetworkCapabilities(it) }
            .firstOrNull { it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) }
            ?: return true
        return !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
