package com.kuhy.focus_owner

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileDescriptor
import java.io.PrintWriter
import org.json.JSONObject

/**
 * Resident watcher that applies the home lock within seconds of arriving.
 *
 * The 15-minute alarm cadence cannot do that, and on 2026-12-08 it did not do
 * it at all: the pass before arrival reused a 29-minute-old GPS fix from the
 * walk home and the phone sat in AWAY at the centre of the fence. Between
 * passes the process is frozen, so nothing could notice the arrival -- and a
 * PendingIntent network callback was measured useless on this Pixel (see
 * [VpnCheckAlarm]). Hence a foreground service: the process stays alive and
 * unfrozen, location updates keep coming in the background, and an in-process
 * network callback actually fires.
 *
 * Two triggers, either one starts a pass ([EnforcementService], fresh fix):
 *  - a fix inside the fence, at a cadence that tightens to 5 s near home
 *    ([HomeWatchLogic.intervalMs]);
 *  - the Wi-Fi associating with a learned home access point ([HomeWifi]).
 *
 * While the last pass already has the phone inside, location updates stop:
 * arrival is the only thing this watches, and sitting at home all evening must
 * not keep GPS running. The pass that records AWAY switches them back on via
 * the shared preference listener.
 */
class HomeWatchService : Service() {

    private val main by lazy { ContextCompat.getMainExecutor(this) }
    private var radiusM: Double? = null
    private var currentIntervalMs: Long? = null
    private var lastTriggerMs = 0L
    private var started = false
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private val banned by lazy { BannedApps(applicationContext) }

    private val listener = LocationListener { onFix(it) }

    private val passState = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == EnforcementRunner.KEY_WAS_INSIDE) refreshLocationRequest(null)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Every start, not just the first: each startForegroundService call
        // owes a startForeground, and this is what keeps the process unfrozen.
        val foreground = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    buildNotification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
                )
            } else {
                startForeground(NOTIFICATION_ID, buildNotification())
            }
        }.onFailure { Log.e(FocusDeviceAdminReceiver.TAG, "home watch: no foreground", it) }
            .isSuccess
        if (!foreground) {
            // Retried by the next pass or minute alarm via ensureRunning.
            running = false
            stopSelf()
            return START_NOT_STICKY
        }
        if (!started) {
            started = true
            running = true
            radiusM = runCatching { FocusPolicy.load(this).home.radiusM }.getOrNull()
            prefs().registerOnSharedPreferenceChangeListener(passState)
            watchWifi()
            refreshLocationRequest(null)
            link = PhoneLink(applicationContext).also { it.start() }
            banned.watch()
            Log.i(FocusDeviceAdminReceiver.TAG, "home watch: started")
        }
        // Sticky: if the system kills it, it comes back without waiting for
        // the next pass to notice.
        return START_STICKY
    }

    /** For a look by hand, see [StandInList]. Each such dump makes Android wake all frozen apps for 10 s. */
    override fun dump(fd: FileDescriptor?, writer: PrintWriter, args: Array<out String>?) =
        StandInList.lines(applicationContext).forEach(writer::println)

    override fun onDestroy() {
        running = false
        if (started) banned.stop()
        link?.stop()
        link = null
        runCatching { locationManager()?.removeUpdates(listener) }
        prefs().unregisterOnSharedPreferenceChangeListener(passState)
        networkCallback?.let { cb ->
            runCatching { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) }
        }
        super.onDestroy()
    }

    private fun onFix(location: Location) {
        val radius = radiusM ?: return
        val home = readHome() ?: return
        val distance = EnforcementDecision.haversineMetres(
            home.first, home.second, location.latitude, location.longitude,
        )
        val accuracy = if (location.hasAccuracy()) location.accuracy.toDouble() else null
        if (HomeWatchLogic.insideFence(distance, radius)) {
            maybeTrigger("fix ${distance.toInt()} m ±${accuracy?.toInt()} ${location.provider}")
        }
        refreshLocationRequest(HomeWatchLogic.intervalMs(distance, accuracy, radius))
    }

    /** Synchronized: fixes arrive on main, Wi-Fi changes on the connectivity thread. */
    @Synchronized
    private fun maybeTrigger(why: String) {
        val now = System.currentTimeMillis()
        if (!HomeWatchLogic.shouldTrigger(true, lastPassInside(), now, lastTriggerMs)) return
        lastTriggerMs = now
        Log.i(FocusDeviceAdminReceiver.TAG, "home watch: arrival ($why) -> pass")
        EnforcementService.start(applicationContext, freshFix = true)
    }

    /**
     * (Re-)registers location updates at [intervalMs], or stops them while the
     * last pass is inside. Null keeps the current band (or starts the fastest
     * one when there is none yet).
     */
    private fun refreshLocationRequest(intervalMs: Long?) {
        val manager = locationManager() ?: return
        if (lastPassInside() || readHome() == null) {
            if (currentIntervalMs != null) {
                manager.removeUpdates(listener)
                currentIntervalMs = null
                Log.i(FocusDeviceAdminReceiver.TAG, "home watch: at home, location paused")
            }
            return
        }
        val wanted = intervalMs ?: currentIntervalMs ?: HomeWatchLogic.INTERVALS_MS.first()
        if (wanted == currentIntervalMs) return
        runCatching {
            manager.removeUpdates(listener)
            for (provider in PROVIDERS) {
                if (provider != LocationManager.PASSIVE_PROVIDER &&
                    !manager.isProviderEnabled(provider)
                ) {
                    continue
                }
                request(manager, provider, if (provider == LocationManager.PASSIVE_PROVIDER) 0L else wanted)
            }
            currentIntervalMs = wanted
            Log.i(FocusDeviceAdminReceiver.TAG, "home watch: fix every ${wanted / 1000} s")
        }.onFailure { Log.w(FocusDeviceAdminReceiver.TAG, "home watch: location request failed", it) }
    }

    @Suppress("MissingPermission") // Self-granted by the device owner every pass.
    private fun request(manager: LocationManager, provider: String, intervalMs: Long) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val request = if (provider == LocationManager.PASSIVE_PROVIDER) {
                LocationRequest.Builder(LocationRequest.PASSIVE_INTERVAL)
                    .setMinUpdateIntervalMillis(1_000L)
                    .build()
            } else {
                LocationRequest.Builder(intervalMs)
                    .setQuality(LocationRequest.QUALITY_HIGH_ACCURACY)
                    .setMinUpdateIntervalMillis(intervalMs)
                    .build()
            }
            manager.requestLocationUpdates(provider, request, main, listener)
        } else {
            manager.requestLocationUpdates(provider, intervalMs, 0f, listener, Looper.getMainLooper())
        }
    }

    /** In-process Wi-Fi watch: fires on association, with the BSSID unredacted. */
    private fun watchWifi() {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val callback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    val bssid = (caps.transportInfo as? WifiInfo)?.bssid
                    if (HomeWifi.isHome(applicationContext, bssid)) maybeTrigger("home wifi")
                }
            }
        } else {
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (HomeWifi.isOnHomeWifi(applicationContext)) maybeTrigger("home wifi")
                }
            }
        }
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        runCatching { cm.registerNetworkCallback(request, callback) }
            .onSuccess { networkCallback = callback }
            .onFailure { Log.w(FocusDeviceAdminReceiver.TAG, "home watch: wifi watch failed", it) }
    }

    private fun lastPassInside(): Boolean =
        prefs().getBoolean(EnforcementRunner.KEY_WAS_INSIDE, false)

    private fun prefs() =
        getSharedPreferences(EnforcementRunner.PREFS_NAME, Context.MODE_PRIVATE)

    private fun locationManager(): LocationManager? =
        getSystemService(LocationManager::class.java)

    /**
     * Read per fix rather than cached, so "set home" takes effect without a
     * restart. Same file and validation as [HomeLocationStore].
     */
    private fun readHome(): Pair<Double, Double>? = runCatching {
        val json = JSONObject(File(filesDir, "home_location.json").readText())
        val lat = json.getDouble("latitude")
        val lon = json.getDouble("longitude")
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) null else lat to lon
    }.getOrNull()

    private fun buildNotification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            // Same channel as EnforcementService: one low-importance "Focuser".
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Focuser", NotificationManager.IMPORTANCE_LOW),
            )
        }
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "focus_enforcement"

        /** Distinct from EnforcementService's 1, whose stop would remove it. */
        private const val NOTIFICATION_ID = 2

        private val PROVIDERS = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
        )

        /** In-process flag; resets with the process, which is exactly when a restart is due. */
        @Volatile
        internal var running = false
            private set

        /** The PC's way to this phone; it lives here because this service always runs. */
        @Volatile
        private var link: PhoneLink? = null

        /**
         * Starts the watcher unless this process already runs it. Called from
         * every pass, the minute alarm, boot and app launch, so a kill is
         * repaired within a minute of the phone being awake.
         */
        fun ensureRunning(context: Context) {
            if (running) {
                link?.tick()
                return
            }
            runCatching {
                val intent = Intent(context, HomeWatchService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }.onFailure { Log.w(FocusDeviceAdminReceiver.TAG, "home watch: start refused", it) }
        }
    }
}
