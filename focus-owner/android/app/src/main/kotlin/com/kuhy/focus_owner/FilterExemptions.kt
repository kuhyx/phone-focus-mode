package com.kuhy.focus_owner

/** kuhy's Messenger client (kuhyx/foss-messenger-client). Hidden at home. */
internal const val MESSENGER = "io.itch.kuhyx.messenger"

/** kuhy's app for all his chats (kuhyx/unified-messenger), Messenger too. Hidden at home. */
internal const val UNIFIED = "io.itch.kuhyx.unified"

/** The service, named the same in both apps, that keeps one connected, so that new messages arrive. */
internal fun messengerService(app: String) = "$app.MessengerService"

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
 *
 * [UNIFIED], kuhy, 2026-12-24 ("yes it should"): it replaces [MESSENGER], with
 * the same Messenger code and the same need for these two hosts.
 *
 * Finanse, his app for bills and taxes, kuhy, 2026-12-29 ("yes"): for the
 * store's reason, to reach his PC over mobile data from a Wi-Fi that keeps it
 * out. Its pages for the bills are locked to their own sites, the web view of
 * its firm's side is not.
 */
internal val FILTER_EXEMPT = listOf("com.kuhy.app_store", "com.kuhy.personal_finance", MESSENGER, UNIFIED)

/**
 * Whether the filter has to exempt [app], which Android just reported as
 * installed. It reports an update, and an app that the sweep shows again, in
 * the same way: those keep their uid, and with it the exemption.
 */
internal fun needsNewExemption(app: String?, uid: Int, exemptUids: Set<Int>) =
    app in FILTER_EXEMPT && uid !in exemptUids

/**
 * Starts [MESSENGER] and [UNIFIED] once the sweep has stopped hiding them: a
 * hidden app gets no broadcast, so nothing else would. Their exemption needs no
 * help, because Android finds a hidden app's uid too (emulator, API 36,
 * 2026-12-23).
 */
internal fun reviveMessengers(
    restoredNow: List<String>,
    startApp: (String) -> Unit,
    onFailure: (String, Throwable) -> Unit,
) {
    for (app in listOf(MESSENGER, UNIFIED)) {
        if (app in restoredNow) runCatching { startApp(app) }.onFailure { onFailure(app, it) }
    }
}
