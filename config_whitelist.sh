#!/bin/bash
# config_whitelist.sh -- the app allowlists: WHITELIST (day), NIGHT_WHITELIST
# (curfew), LOCKDOWN_WHITELIST (missed-workday lockdown) and the prefix lists. Split out of config.sh on 2026-09-18 for the
# 250-line cap; the content and its rationale comments are unchanged.
#
# Sourced by config.sh, which exports SCRIPT_DIR first. focus_policy.loader
# follows that include, so editing here is the same as editing config.sh.

# WHITELISTED APPS -- always enabled, even in focus mode.
# see docs/DOCS-policy-lists.md#whitelisted-apps

export WHITELIST="
# Rewritten 2026-08-11 for the unrooted Pixel 6a under Device Owner. The list
# it replaced described the rooted Blackview and named apps this phone does not
# have. Everything absent from this list is hidden while at home, including
# every browser -- so no link opens at all until you leave the geofence.

# --- Launcher (MUST be listed: hiding it leaves no home screen) ---
com.google.android.apps.nexuslauncher

# --- The enforcer and the WireGuard tunnel (hiding either is unrecoverable) ---
com.kuhy.focus_owner
com.zaneschepke.wireguardautotunnel

# --- Phone, messaging, contacts (Polish UI: telefon / wiadomosci) ---
org.fossify.phone
org.fossify.messages
org.fossify.contacts
# com.facebook.orca (Messenger) was here until 2026-09-18. Removed so it is
# hidden at home and in the curfew like everything else; it stays visible
# away from home. Chat with friends moved to the PC, where messenger.com is
# allowed and the facebook.com feed is not.
# see docs/DOCS-policy-lists.md#why-comfacebookorca-left-the-day-list
# com.leetcode.android: added 2026-11-27, day only (not night, not lockdown).
# The leetcode-guard phone app opens a lock problem in it (kuhy: always
# allowed, it is the app the lock wants you to use).
com.leetcode.android
# com.whatsapp: added 2026-11-23, day only (not night, not lockdown). WhatsApp
# Web on the PC needs a live primary device on this phone: a hidden app cannot
# run, and a linked PC logs out after ~14 days with the phone app offline.
com.whatsapp
# org.thoughtcrime.securesms: added 2026-08-29, night exemption added the same
# day. Corrected on 2026-08-29: this entry used to say the signal-bot runs as a
# LINKED DEVICE of this account and would become unre-linkable if Signal were
# hidden. That is wrong. The bot has its OWN registered number and is its own
# primary device -- GET /v1/devices for it returns a single device with id 1,
# and a linked device would be id 2 or higher. Hiding Signal here costs the bot
# nothing. It is whitelisted because it is kuhy's messaging app, in the same
# category as the fossify phone/messages/contacts entries above, and because
# adding the bot to a new group can only be done from the phone app.
# see docs/DOCS-policy-lists.md#why-orgthoughtcrimesecuresms-is-in-the-night-list
org.thoughtcrime.securesms
# im.molly.app: added 2026-12-23 (kuhy: set it up). Molly is the free Signal app; his chats
# moved into it and Signal was uninstalled the same day, so it has Signal's night and
# lockdown entries too.
im.molly.app

# --- Banking and identity (all device-paired over SMS; see docs) ---
pl.mbank
com.revolut.revolut
pl.infakt.infakt
pl.nask.mobywatel
com.kunzisoft.keepass.libre

# --- kuhy's own apps ---
# com.kuhy.a11ydump: android_ui's test-only helper (no UI, no network, never
# launched). am instrument runs it to read a session's virtual display by
# element; hidden, every android_ui --display call fails. It has no
# launcher icon, but the sweep covers all installed apps, not launchable ones.
com.kuhy.a11ydump
# com.kuhy.app_store: kuhy's own app store (kuhyx/app-store), installs and updates his apps from the
# dufs shelf; it accepts only his release key and com.kuhy./dev.kuhy./com.kadonoakari/io.itch.kuhyx. packages.
com.kuhy.app_store
com.kuhy.book_guard_app
# com.kuhy.calculator, .camera, .clock, .diagnostics (hardware tests), .files, .phone (calls, contacts, SMS) and .recorder: kuhy's own
# replacements for the stock apps (kuhyx/foss-phone-suite).
com.kuhy.calculator
com.kuhy.camera
# com.kuhy.claude_phone: Claude Code on the phone (kuhyx/claude-phone), day only: see NIGHT_BLOCKED_PACKAGES below.
com.kuhy.claude_phone
com.kuhy.clock
com.kuhy.cs2_coach
com.kuhy.daily_limits
com.kuhy.diagnostics
com.kuhy.diet_guard_app
com.kuhy.dufs_client
com.kuhy.epopeja_karta
com.kuhy.files
# com.kuhy.google_calendar_client: kuhy's own Google Calendar app (kuhyx/google-calendar-client).
com.kuhy.google_calendar_client
com.kuhy.habit_stack
com.kuhy.home_guard
com.kuhy.leetcode_guard
com.kuhy.home_inventory
com.kuhy.kartka
com.kuhy.logo_review
com.kuhy.lyricanki
# com.kuhy.margin_call: MarginCall, kuhy's financial-warfare sim game (kuhyx/margin-call app/).
com.kuhy.margin_call
# com.kuhy.mail_client: kuhy's own mail client, Gmail and Proton (kuhyx/mail-client).
com.kuhy.mail_client
# com.kuhy.mahjong: Android shell for the Mahjong Teacher site (kuhyx/mahjong-teacher app/).
com.kuhy.mahjong
# com.kuhy.osm_transit_planner: kuhy's public transport trip planner (kuhyx/osm-transit-planner).
com.kuhy.osm_transit_planner
# com.kuhy.personal_finance: kuhy's money app (kuhyx/personal-finance), the phone
# end of the Allegro gate (asks the PC for one thing), bills and the 2034 goal.
com.kuhy.personal_finance
com.kuhy.phone
com.kuhy.punchme
# com.kuhy.punchme.sandbox: the punchme app's sandbox flavor -- its own
# package and data, so test punches never reach the real synced timesheet.
# Deployed by phone_deploy.sh --flavor sandbox.
com.kuhy.punchme.sandbox
com.kuhy.recorder
# com.kuhy.remont: room survey app for the bathroom renovation (kuhyx/remont).
com.kuhy.remont
# com.introlab.rtabmap: RTAB-Map 3D room scanner (ARCore), built from introlab's
# android30 Docker image for the bathroom scan; kuhy 2026-12-13.
com.introlab.rtabmap
com.kuhy.restaurant_rater
com.kuhy.signalbot_remote
com.kuhy.sufler
com.kuhy.todo_implementer
com.kuhy.tutor
com.kuhy.umbrella
com.kuhy.untools
# com.kuhy.vesktop_mobile: Cordling, kuhy's Discord client (kuhyx/vesktop-mobile).
# kuhy 2026-12-23: allowed all day; the com.kuhy prefix covers the night.
com.kuhy.vesktop_mobile
# The phone versions of kuhy's browser tools and games (todo f53965b9): each runs from its own files, with no network
# access. Built by kuhyx/utils site_app, or by Godot for the last two.
com.kuhy.artgate_gen
com.kuhy.awesome_mcp_explorer
com.kuhy.cc_token_lens
com.kuhy.draft_studio
com.kuhy.gpu_mvs
com.kuhy.js_cards
com.kuhy.mangatl
com.kuhy.random_jpg
com.kuhy.sql_drills
com.kuhy.system_maintenance
com.kuhy.parody_factory_builder
com.kuhy.d30_artillery_sim
com.kuhy.fifteen_dollar_siege
com.kuhy.wake_alarm_sync
com.kuhy.workout_app
# com.kuhy.workout_app.sandbox: the workout app's sandbox flavor -- its own
# package and data, so a whole workout can be driven on the phone without
# touching the real one. Deployed by phone_deploy.sh --flavor sandbox.
com.kuhy.workout_app.sandbox
dev.kuhy.todo
# kuhy 2026-10-03: his own game, allowed always (also night + lockdown lists).
com.kadonoakari.game
# io.itch.kuhyx.herosi: Herosi, kuhy's own game (kuhyx/herosi). kuhy 2026-12-23: allowed like his other games, so
# day and night (exact name in both lists: no prefix covers it), not in a workday lockdown.
io.itch.kuhyx.herosi

# --- Daily utility ---
com.google.android.calendar
com.google.android.deskclock
com.google.android.apps.maps
# net.osmand: OsmAnd from Play, offline maps. kuhy 2026-12-23: allowed by day, like Google Maps.
net.osmand
# net.sourceforge.opencamera: Open Camera, to replace Pixel Camera. kuhy 2026-12-23: allowed by day.
net.sourceforge.opencamera
# com.oksigenia.oksigenia_sos: Oksigenia SOS, to replace Personal Safety. kuhy 2026-12-23: allowed day, night and in a lockdown.
com.oksigenia.oksigenia_sos
com.sosauce.cutecalc
com.ichi2.anki
com.metrolist.music
com.kuhy.tunedeck

# --- Home appliances (Viomi V3 robot vacuum; no abuse potential) ---
# Both installed from Play-stamped APKs: Xiaomi Home pairs the robot and holds
# the cloud token; com.mervio.viomi is Viomi's own app (Mervio = Viomi overseas).
# com.mervio.viomi is PairIP-wrapped like infakt, so it only starts where Play
# is visible (AWAY branch); at home it shows a Check that Google Play is enabled dialog.
# see docs/DOCS-policy-play-store.md#why-it-is-not-blocked-away-from-home-and-cannot-be
com.xiaomi.smarthome
com.mervio.viomi
# Home Assistant companion (F-Droid minimal flavour, no Play Services): the FOSS
# UI for the PC-hosted Home Assistant that drives the vacuum over the LAN.
io.homeassistant.companion.android.minimal

# com.android.vending is NOT here and must not be re-added. Play is hidden at
# home, day and night, and shown only on the AWAY branch -- absence from this
# list AND from NIGHT_WHITELIST is what produces that. It is NOT in
# ALWAYS_BLOCKED_PACKAGES either, because infakt cannot start without Play:
# see docs/DOCS-policy-play-store.md#why-the-play-store-is-blocked-at-home-only
# NEVER put a dollar-sign reference or a double quote in this string, not even
# in a comment: both break the list silently.

# --- Workout tracking (always beneficial; must stay enabled to export runs) ---
org.runnerup
org.runnerup.free
"

# ALLOWED PACKAGE PREFIXES -- why prefixes, and how narrow to keep them:
# see docs/DOCS-policy-lists.md#allowed-package-prefixes

export ALLOWED_PREFIXES="
# Tachiyomi per-source extension apks (the reader app itself is gone).
eu.kanade.tachiyomi
# kuhy's own apps, day and night, including ones not written yet.
# see docs/DOCS-policy-lists.md#why-every-comkuhy-devkuhy-package-is-allowed-by-prefix
# NO TRAILING DOT: com.kuhy. matches nothing at all.
com.kuhy
dev.kuhy
# kuhy 2026-10-03: his own game (Kado no Akari), allowed always.
com.kadonoakari
"

# Prefixes that survive the curfew as well. Must be a subset of
# $ALLOWED_PREFIXES, mirroring the NIGHT_WHITELIST/WHITELIST subset rule.
export NIGHT_ALLOWED_PREFIXES="
eu.kanade.tachiyomi
# Same two prefixes as the day list: kuhy's apps stay reachable in the curfew.
com.kuhy
dev.kuhy
# kuhy 2026-10-03: his own game (Kado no Akari), allowed always.
com.kadonoakari
"

# NIGHT CURFEW WHITELIST -- what stays enabled at night and why, plus the
# prefix exception: see docs/DOCS-policy-lists.md#night-curfew-whitelist

export NIGHT_WHITELIST="
# Curfew (23:00-05:00 at home) is strictly tighter than the day list: only what
# is needed to answer the phone, reach a bank, or handle an emergency. Rewritten
# 2026-08-11 alongside the day list.
com.kuhy.focus_owner
com.google.android.apps.nexuslauncher
org.fossify.phone
org.fossify.messages
org.fossify.contacts
pl.mbank
com.revolut.revolut
pl.infakt.infakt
pl.nask.mobywatel
com.kunzisoft.keepass.libre
com.kuhy.wake_alarm_sync
com.google.android.deskclock
com.metrolist.music
com.kuhy.tunedeck
org.runnerup
org.runnerup.free
# dev.kuhy.todo: deliberate loosening of the night rule.
# see docs/DOCS-policy-lists.md#why-devkuhytodo-is-in-the-night-list
dev.kuhy.todo
# com.kuhy.punchme: same reason as dev.kuhy.todo -- keeps the deploy path
# open. see docs/DOCS-policy-lists.md#why-comkuhypunchme-is-in-the-night-list
com.kuhy.punchme
# com.kuhy.punchme.sandbox: same as above, for the sandbox flavor.
com.kuhy.punchme.sandbox
# com.kuhy.dufs_client is deliberately NOT here. It is night-blocked instead
# by the NIGHT_BLOCKED_PACKAGES list further down this file (no dollar sign
# here -- see the NEVER-put-a-dollar-sign warning above).
# docs/DOCS-night-blocked.md#why-comkuhydufs_client-is-night-blocked
# com.kuhy.workout_app: was day-only, so the curfew hid it. Covered by the
# com.kuhy prefix above; listed here too so this stays a readable inventory.
com.kuhy.workout_app
# com.kuhy.workout_app.sandbox: same as above, for the sandbox flavor.
com.kuhy.workout_app.sandbox
# org.thoughtcrime.securesms: messaging, same category as the fossify phone,
# messages and contacts entries that are already here -- the curfew keeps you
# reachable, and Signal is where kuhy is actually reached.
# see docs/DOCS-policy-lists.md#why-orgthoughtcrimesecuresms-is-in-the-night-list
org.thoughtcrime.securesms
# im.molly.app: took over from Signal 2026-12-23, same reason.
im.molly.app
# kuhy 2026-10-03: his own game, allowed always -- a deliberate exception to the curfew rule.
com.kadonoakari.game
# kuhy 2026-12-23: his own game Herosi, day and night like com.kuhy.margin_call (which the com.kuhy prefix covers).
io.itch.kuhyx.herosi
# com.oksigenia.oksigenia_sos: the emergency app. kuhy 2026-12-23: works at night too.
com.oksigenia.oksigenia_sos
"

# NIGHT-BLOCKED PACKAGES -- day-allowed apps denied during curfew even though
# $ALLOWED_PREFIXES / $NIGHT_ALLOWED_PREFIXES would otherwise cover them.
# Exists because com.kuhy is a blanket night guarantee for every app kuhy
# writes, present or future, and a single app within it can need a narrower
# night rule without weakening that guarantee for the rest.
# see docs/DOCS-night-blocked.md#why-comkuhydufs_client-is-night-blocked
# and docs/DOCS-night-blocked.md#why-comkuhyclaude_phone-is-night-blocked
export NIGHT_BLOCKED_PACKAGES="
com.kuhy.claude_phone
com.kuhy.dufs_client
"

# WORKDAY LOCKDOWN WHITELIST -- what stays enabled while wake-alarm's
# missed-workday lockdown is in force (LOCKDOWN_UNTIL_EOD, possibly several
# days, home or away). Narrower than the night list: calls, SMS, Signal, maps,
# banking + the password manager that holds the TOTP seeds, wake-alarm, todo,
# RunnerUp and punchme.
# Exact names only -- the com.kuhy / dev.kuhy prefixes deliberately do NOT
# apply here, or every kuhy app would survive the lockdown. Must be a subset
# of WHITELIST. SYSTEM_NEVER_DISABLE and the launcher still apply on top.
# No transit/ticket app is installed, so none is listed.
# see docs/DOCS-workday-lockdown.md
export LOCKDOWN_WHITELIST="
com.google.android.apps.nexuslauncher
com.kuhy.focus_owner
# com.oksigenia.oksigenia_sos: the emergency app. kuhy 2026-12-23: works in a lockdown too.
com.oksigenia.oksigenia_sos
org.fossify.phone
org.fossify.messages
org.fossify.contacts
org.thoughtcrime.securesms
im.molly.app
com.google.android.apps.maps
pl.mbank
com.revolut.revolut
pl.infakt.infakt
pl.nask.mobywatel
com.kunzisoft.keepass.libre
com.kuhy.wake_alarm_sync
dev.kuhy.todo
# Kept on purpose: the lockdown targets distractions, not obligations.
# RunnerUp exports the TCX that screen-locker's workout verification reads;
# punchme is the work-hours tracker, needed on exactly the workdays a lockdown
# hits. Only the real punchme -- its .sandbox flavor is for test punches.
org.runnerup
org.runnerup.free
com.kuhy.punchme
com.kuhy.workout_app
com.kuhy.workout_app.sandbox
com.kuhy.diet_guard_app
com.kuhy.book_guard_app
com.kuhy.leetcode_guard
com.leetcode.android
com.kuhy.tutor
com.kuhy.habit_stack
com.kuhy.daily_limits
com.kuhy.home_guard
com.ichi2.anki
com.google.android.calendar
com.sosauce.cutecalc
com.kuhy.tunedeck
com.metrolist.music
# kuhy 2026-10-03: his own game, allowed always -- a deliberate exception to the distraction rule.
com.kadonoakari.game
"
