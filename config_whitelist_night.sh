#!/bin/bash
# config_whitelist_night.sh -- the night curfew lists (NIGHT_ALLOWED_PREFIXES,
# NIGHT_WHITELIST, NIGHT_BLOCKED_PACKAGES) and LOCKDOWN_WHITELIST (missed-workday
# lockdown). The day lists are in config_whitelist.sh.
#
# Sourced by config.sh, which exports SCRIPT_DIR first. focus_policy.loader
# follows that include, so editing here is the same as editing config.sh.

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
# pl.pkobp.iko: the PKO bank app (IKO). kuhy 2026-12-30: always available, like mBank.
pl.pkobp.iko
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
# helium314.keyboard: HeliBoard, the keyboard that replaces Gboard. kuhy 2026-12-24: works at night too.
helium314.keyboard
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
# helium314.keyboard: HeliBoard, the keyboard that replaces Gboard. kuhy 2026-12-24: works in a lockdown too.
helium314.keyboard
org.fossify.phone
org.fossify.messages
org.fossify.contacts
org.thoughtcrime.securesms
im.molly.app
com.google.android.apps.maps
pl.mbank
# pl.pkobp.iko: the PKO bank app (IKO). kuhy 2026-12-30: always available, like mBank.
pl.pkobp.iko
com.revolut.revolut
pl.infakt.infakt
pl.nask.mobywatel
com.kunzisoft.keepass.libre
com.kuhy.wake_alarm_sync
# com.kuhy.clock: kuhy's own clock, to replace Google Clock. kuhy 2026-12-24: its alarms must ring in a lockdown too.
com.kuhy.clock
# com.kuhy.phone and the rest of kuhy's stock-app replacements (kuhyx/foss-phone-suite). kuhy 2026-12-24: all of them
# work in a lockdown. The phone app is the one that takes his calls and texts.
com.kuhy.phone
com.kuhy.camera
com.kuhy.recorder
com.kuhy.calculator
com.kuhy.files
# com.kuhy.diagnostics: tests the phone's screen, sensors, sound, cameras and battery. kuhy 2026-12-24, asked whether it
# should work in a lockdown: yes it should.
com.kuhy.diagnostics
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
