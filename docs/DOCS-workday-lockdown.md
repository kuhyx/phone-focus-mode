# Workday lockdown whitelist

`config_whitelist_night.sh` holds the list `LOCKDOWN_WHITELIST`.
The app calls the list `lockdown_allowed_packages`.
You miss a work day.
The phone shows only these apps.
It does this in each place, day and night.
`LOCKDOWN_UNTIL_EOD` starts it.
The day `until` ends it.
`LIFT_LOCKDOWN` stops it.
`~/src/wake-alarm/DOCS-wake-enforcement.md` has the rules.

- **Exact names only.** The `com.kuhy` / `dev.kuhy` / tachiyomi prefixes do
  not apply in this tier, or every kuhy app would survive a lockdown that
  exists to take them away. `SYSTEM_NEVER_DISABLE` and the launcher still do.
- **Subset of `WHITELIST`, not of `NIGHT_WHITELIST`.** Maps is day-only but is
  what a lockdown spent away from home needs; music and the workout/punchme
  sandbox flavours are night-allowed but dropped here. `focus_policy/model.py` enforces the subset.
- **Unconfigured is not empty.** Deleting the variable omits the key, and the
  enforcer falls back to the night list. An empty list would hide the dialer.
- **Categories:** calls/contacts/SMS (fossify), Signal, Google Maps, banking
  (mBank, Revolut, infakt) plus mObywatel, KeePassDX (holds the TOTP seeds; no
  dedicated authenticator app is installed), wake-alarm, todo, the launcher and
  the enforcer. No transit/ticket app is installed, so none is listed.
- `helium314.keyboard` takes the place of the Google one.
  With no keys, you can not type your code.
- `com.kuhy.clock` takes the place of the Google clock.
  It must wake you on these days too.
- `tests/test_policy_heliboard_clock.py` checks the two.
- `com.kuhy.phone` takes calls and texts.
  The list keeps `com.kuhy.camera` and `com.kuhy.recorder` too.
  It also keeps `com.kuhy.calculator` and `com.kuhy.files`.
  `com.kuhy.diagnostics` tests the phone's parts, so it stays too.
  `tests/test_policy_phone_suite.py` checks the six.
- **Obligations stay.** The lockdown targets distractions, not duties:
  RunnerUp (`org.runnerup`, `org.runnerup.free`) exports the TCX files
  screen-locker's workout verification reads, and punchme
  (`com.kuhy.punchme`) is the work-hours tracker, needed on exactly the
  workdays a lockdown hits. `com.kuhy.punchme.sandbox` is the test-punch
  flavour and stays hidden.
- **One deliberate distraction.** kuhy's own game, Kado no Akari
  (`com.kadonoakari.game`), is on this list and on the day and curfew lists
  by his explicit request (2026-10-03: "whitelist permanently everywhere and
  always"). It weakens the lockdown on purpose; `tests/test_policy_own_game.py`
  pins it so a rewrite of the lists cannot drop it silently.
- **Length is capped.** One signal can lock through today + 4 days at most
  (5 calendar days, `MAX_LOCKDOWN_DAYS` in `WorkdayLockdown.kt`, matching
  `STICK_LOCKDOWN_MAX_DAYS` in wake-alarm). A later `until` is clamped, so a
  sender bug cannot lock the phone indefinitely. A shorter signal never
  shortens an existing lockdown; `LIFT_LOCKDOWN` ends one immediately.
