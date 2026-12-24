# Night-blocked apps

`config_whitelist_night.sh` holds the list `NIGHT_BLOCKED_PACKAGES`.
The phone hides these apps at night.
`DOCS-policy-lists.md` has the other lists.

## Why com.kuhy.dufs_client is night-blocked

Client for the self-hosted dufs file server. Added to `WHITELIST` (day list)
2026-08-25, and to `NIGHT_WHITELIST` the same day at explicit request: allowed
always, at home and inside the curfew window alike, reasoning it as
infrastructure in the same category as the password manager
(`com.kunzisoft.keepass.libre`).

**Reversed 2026-09-23, at explicit request.** dufs is still allowed at home
during the day and away from home at any hour -- only the curfew branch
changed. The app is now in `NIGHT_BLOCKED_PACKAGES`
(`focus_policy.model.FocusPolicy.night_blocked_packages`), a new policy tier
that wins over both `NIGHT_WHITELIST` and a matching entry in
`NIGHT_ALLOWED_PREFIXES`.

That last part is why a new tier was needed rather than just deleting the
`NIGHT_WHITELIST` line: `com.kuhy.dufs_client` also matches the `com.kuhy`
prefix in `NIGHT_ALLOWED_PREFIXES` (see DOCS-policy-lists.md), which by itself would still
have kept it visible at night. Removing `com.kuhy` from the night prefix list
instead was rejected -- that prefix exists specifically so an app kuhy has not
written yet is allowed the moment it is installed, and dropping it would
resurrect the exact bug it was added to fix on 2026-08-26 (new `com.kuhy.*`
apps silently hidden every night until someone remembered to list them). One
named app now gets a narrower rule without weakening that guarantee for every
other app under the same prefix.

Enforcement precedence during curfew, both in `focus_policy.model.FocusPolicy`
and its Kotlin mirror `FocusPolicy.kt`: a protected system package (never
disabled) always wins; then `night_blocked_packages` (deny); then
`night_allowed_packages` or a `night_allowed_prefixes` match (allow); anything
else is denied. `night_blocked_packages` must be a subset of the day
`allowed_packages`, must not also appear in `night_allowed_packages`, and must
not name the launcher or any protected package -- `FocusPolicy.__post_init__`
raises `PolicyError` rather than accept a self-contradictory or
lock-out-capable policy.

On the Pixel 6a, "hidden" is `DevicePolicyManager.setApplicationHidden`, not
an uninstall -- reversible, no data loss, just unreachable from 23:00 to
05:00 while at home (`focus-owner/.../PolicyPinning.kt`). The rooted legacy
shell path (`daemon_apps.sh`) needs no equivalent change: it matches
`NIGHT_WHITELIST` exactly and ignores `$NIGHT_ALLOWED_PREFIXES` and
`$NIGHT_BLOCKED_PACKAGES` entirely (see "One divergence" in DOCS-policy-lists.md), so removing
the `NIGHT_WHITELIST` entry was already enough there.

## Why com.kuhy.claude_phone is night-blocked

Claude Code on the phone (kuhyx/claude-phone), added 2026-12-22. It is a full
Debian terminal with an AI that can do anything a computer can, so at 02:00 it
is exactly what the curfew is there to stop. Same rule as `dufs_client` above:
allowed all day, and away from home at any hour; hidden at home during curfew.
Hiding the app ends its tabs, but keeps its files.
