package com.kuhy.focus_owner

/** kuhy's Messenger client (kuhyx/foss-messenger-client). Hidden at home. */
internal const val MESSENGER = "io.itch.kuhyx.messenger"

/** The service that keeps [MESSENGER] connected, so that new messages arrive. */
internal const val MESSENGER_SERVICE = "$MESSENGER.MessengerService"

/**
 * The apps outside the DNS filter's VPN.
 *
 * The app store, kuhy, 2026-12-22 ("exempt from focus filter"): Android lets an
 * app pick mobile data over a Wi-Fi that blocks it only when no VPN covers it.
 * It shows no web pages and installs only his own apps.
 *
 * [MESSENGER], kuhy, 2026-12-23 ("yes exempt it"): it cannot log in without
 * www.facebook.com and m.facebook.com, which stay blocked for every other app.
 * It opens Facebook's groups, events and notifications, and refuses the feeds
 * by itself.
 */
internal val FILTER_EXEMPT = listOf("com.kuhy.app_store", MESSENGER)

/**
 * Starts [MESSENGER] once the sweep has stopped hiding it: a hidden app gets no
 * broadcast, so nothing else would. Its exemption needs no help, because Android
 * finds a hidden app's uid too (emulator, API 36, 2026-12-23).
 */
internal fun reviveMessenger(
    restoredNow: List<String>,
    startApp: () -> Unit,
    onFailure: (Throwable) -> Unit,
) {
    if (MESSENGER in restoredNow) runCatching(startApp).onFailure(onFailure)
}
