# focus_owner

Device Owner app that enforces focus mode on an unrooted Pixel 6a
(`23181JEGR08034`). It hides apps by GPS distance from home, plus a 22:30–05:00
night curfew (22:00 once the wake alarm reaches 07:00; see
`docs/DOCS-night-curfew.md`), and keeps YouTube hidden everywhere.

**Live and enforcing.** It is provisioned as device owner, pins its own DNS filter
as the always-on VPN (lockdown off), and blocks its own uninstall while enforcing.

The app blocks the hotspot at home.
The hotspot skips the VPN and the DNS lock.
So a PC on it could reach each site.
A USB stick with its own OS did just that.
The app sets `tether_supported` to 0 at home.
Android then starts no hotspot, by `USB`, `Wi-Fi` or `Bluetooth`.
The app needs no role for this.
With the role, the app also sets `DISALLOW_CONFIG_TETHERING`.
With no fix, the app treats you as home.
The app needs a new and good fix to say that you are out.
Out of the house, the app lifts the ban.
At work you keep the hotspot.
`EnforcementDecision.blocksTethering` holds the rule.

## The app store gets three favours

- Your app store stays outside the DNS filter VPN.
- So it can use mobile data when a Wi-Fi blocks it.
- All other apps stay in the filter.
- `StoreInstallProvider` installs an app for the store with no dialog.
- Android shows no message when it does so.
- It takes only an APK signed with your own key.
- If a new build stops the app on your screen, it starts that app.
- It installs the updates of this app too, while the window of this app is closed.
- It answers one other app: `com.kuhy.claude_phone`, which may update itself and nothing else.
- The store is on the list `user_control_disabled_packages`.
- With no such entry, Android stops the background work of the store after a night in hiding.
- That lasts until you open the store.
- The price: Android's settings refuse Force stop and Clear storage for the store.

## Which apps may hold the screen

- The list is `lock_task_packages`. You change it in `focus_policy/packages.py`.
- The LeetCode app and the tutor may keep you in the app until the work is done.
- The phone app and the alarm are on the list too, so a call or an alarm still shows.
- The power menu and the lock screen always work.

## How a decision is made

One pass runs every 15 minutes (and at each curfew boundary), from
`EnforcementService` → `EnforcementRunner.decide()` → `EnforcementDecision.evaluate()`.

There are **five** outcomes, and only the first two look different from the
outside — which is exactly what made this hard to debug before the status
screen existed:

| Reason             | What it does                                                                        |
| ------------------ | ----------------------------------------------------------------------------------- |
| `AWAY`             | Hides only `always_blocked_packages`; everything else is available.                 |
| `AT_HOME`          | Full day allowlist sweep.                                                           |
| `CURFEW`           | Full sweep against the shorter night allowlist.                                     |
| `LOCATION_UNKNOWN` | **Identical sweep to `AT_HOME`** — fail-closed, so losing GPS is not an off switch. |
| `WORKOUT`          | As at home, plus the workout exemptions.                                            |

Plus a sixth state that is not a reason: **no home configured**, which makes the
fence answer "inside" everywhere and so enforces everywhere. The status screen
renders that case explicitly rather than letting it read as `AT_HOME`.

`always_blocked_packages` (YouTube, YouTube Music, Chrome) are exempt from every
branch including `AWAY` and `WORKOUT`, so leaving the house cannot restore them.

## Diagnosing it

**Use the in-app screen, not adb.** Neither adb route works here:

- `run-as` returns `package not debuggable` — device owner requires a release
  build, and making it debuggable would let anyone with adb edit this app's
  state, which is the bypass the whole design exists to close.
- logcat rotates. Measured 2026-08-14: `adb logcat -d -s FocusOwner:V` came back
  **empty** while `dumpsys alarm` showed 82 alarms had fired.

So the durable record is `filesDir/enforcement_log.jsonl`, written by
`EnforcementLog` and read back over the platform channel. The main screen shows
the latest pass — reason, distance vs the fence, fix age/provider/accuracy,
curfew state, and every hidden app with the rule that hid it — and **Debug log**
shows the history. It never records coordinates: distance in metres is enough to
debug a geofence, and this is a home address.

Useful fields when something looks wrong:

- `fix.outcome` — `CACHED_FRESH` / `ACTIVE_OK` / `TIMEOUT` / `NO_PERMISSION` /
  `NO_PROVIDER`. Distinguishes "no fix at the office" from "fuzzed fix at home".
- `fix.accuracy_m` — tens of metres means precise location is live. Hundreds or
  thousands means the app is being fed fuzzed coarse location and the 150 m
  fence cannot be trusted.
- `failure` — set on passes that decided nothing (not provisioned, unreadable
  policy), which otherwise leave no trace at all.

## Location

The geofence needs `ACCESS_FINE_LOCATION`; coarse is fuzzed to a ~1–2 km grid on
Android 12+, against a 150 m radius. The app **self-grants** fine, coarse and
background location every pass via `setPermissionGrantState` (device owner needs
no prompt), and calls `setLocationEnabled(true)`.

Each pass actively requests a fix rather than reading whatever another app
cached, bounded by `ACQUIRE_TIMEOUT_MS` (20 s) and run inside a
`location`-typed foreground service — background location delivery is throttled
too hard otherwise. A cached fix younger than `FRESH_WINDOW_MS` (30 min) is used
as-is; anything older is treated as no fix and fails closed. That window is
deliberately **longer than the 15-minute cadence**: a shorter one would mark the
newest available cache stale on every pass of an idle phone and block everything.

## Policy

Generated from `config.sh`, never hand-edited. Run from the repo root:

```bash
python3 -m focus_policy --config config.sh --secrets config_secrets.sh \
  --redact-home --output focus-owner/assets/policy.json
```

`--secrets` is required even though `--redact-home` blanks the coordinates
again: the loader refuses to start without `HOME_LAT`/`HOME_LON`. The file is
untracked, so in CI (and on any machine that has never set a home location)
point it at a throwaway containing any two numbers — the rendered output is
identical either way. This is exactly what `tests/test_policy_asset_drift.py`
does, and that test is the authority if this block ever drifts again.

`--redact-home` is required — the committed asset must keep `latitude`/
`longitude` null. Real coordinates live only in app-private storage, written by
the app's set-home button (the house-with-plus icon).

**Regenerating is only half of it.** `assets/policy.json` is a Flutter asset
compiled *into the APK*; there is no push-only path for it, and
`scripts/push_home_location.sh` moves coordinates rather than policy. So a
whitelist change reaches the phone only after a rebuild **and** a reinstall.
Editing `config.sh` and regenerating the asset changes nothing on the device
until then — on 2026-08-29 that gap left Signal hidden through a whole night
while the correct policy sat in the repo, because the enforcement pass was
still reading the asset baked into the build from ten hours earlier.

`uninstall_blocked_packages` (from `UNINSTALL_BLOCKED_PACKAGES` in
`focus_policy/packages.py`, default `com.kuhy.workout_app`) are pinned with
`setUninstallBlocked` on every pass, beside the VPN provider: the backstop under
`phone_deploy.sh`'s exit 46 for raw `adb uninstall`. Check it read-only with
`adb shell dumpsys device_policy | grep -i -A3 uninstall`.

Allowlists are exact-match, plus `allowed_prefixes` / `night_allowed_prefixes`
for apps that ship as a package family (Tachiyomi installs every source as its
own apk). Prefixes match whole labels, so `eu.kanade.tachiyomi` covers
`eu.kanade.tachiyomi.extension.all.mangadex` but not `eu.kanade.tachiyomisomething`.

**Sweepable is not the same as hideable.** `blockable_system_packages` decides
which `FLAG_SYSTEM` packages are _eligible for a decision_; `isAllowed` is what
then protects them. Removing an allowed system package from that list does not
protect it, it **freezes** it in whatever state it was last left in — it lands
in neither `packagesToHide` nor `packagesToShow`. Play Store is the live example.

## Build and verify

```bash
cd ~/src/phone-focus-mode/focus-owner
flutter analyze && flutter test
JAVA_HOME=/usr/lib/jvm/java-21-openjdk (cd android && ./gradlew :app:testDebugUnitTest)
JAVA_HOME=/usr/lib/jvm/java-21-openjdk \
  bash ~/.claude/scripts/phone_deploy.sh . --release --shot /tmp/focus-screen.png
```

`JAVA_HOME` is required: the system default JDK 26 breaks the Android Gradle
plugin's `jlink` transform.

Inside an agent session (60 s per action) build in five steps instead, each
< 30 s, arm64 only, then `adb -s <serial> install -r
build/app/outputs/flutter-apk/app-release.apk`:
`scripts/build_apk.sh prep --phone <serial>`, then `dart`, `jvm`, `r8`, `apk`
(one per call, via `~/.claude/scripts/capped.sh`). `prep` derives the
versionCode from the phone the same way `phone_deploy.sh` does; `apk` fails
unless the signer is the kuhy key and the policy asset is bundled.

Otherwise build **through `phone_deploy.sh`**, not a bare `flutter build apk --release`.
Flutter takes the build number from `pubspec.yaml`, which is still `1.0.0+1`,
so a bare build stamps **versionCode 1** and the install is refused with
`INSTALL_FAILED_VERSION_DOWNGRADE` against whatever is already on the phone
(196 on 2026-08-29). The script reads the versionCode actually installed and
passes `--build-number=<installed + 1>`, so it cannot regress; it also does the
`install -r`, the launch and a screenshot. Building by hand means passing that
flag yourself — never "fix" a downgrade error by uninstalling.

You must use a `release` build, since Android takes no `debug` build here.
You can then start a pass from the PC:

```bash
adb shell am broadcast -n com.kuhy.focus_owner/.AdbReceiver -a com.kuhy.focus_owner.action.RUN
```

> **Never** `adb uninstall`, `pm clear`, or wipe this app's data. Uninstalling a
> device owner strands ownership with no holder and a factory reset becomes the
> only exit. `install -r` is safe and preserves the home location.

## The app has no off switch

On 2026-12-29 one tap on the lock shut down focus mode.
So the app lost that button, and it lost the code for it too.
You must not add an off switch back.
`NoReleasePathTest` finds each call to `clearDeviceOwnerApp()` and fails.

You can stop focus mode in just two ways.

- Your PC can put a new build on the phone with `install -r`.
- A full wipe takes the app off the phone.

A bad VPN can cut the phone off the net.
Then you need a new build from the PC.

You set your home just once with the button.
After that only the PC can move it.
You take the phone to the new home first:

```bash
adb shell am broadcast -n com.kuhy.focus_owner/.AdbReceiver -a com.kuhy.focus_owner.action.MOVE_HOME
```

## The PC can use the phone's net by USB

The app lets one PC use the phone's net by `USB`.
The app sets no end date for this.
That PC blocks the same sites on each link, with its hosts file.
You plug in the lead, and the PC does the rest.

- `phone_link/usb_uplink.py` runs on the PC and tests the PC's own line.
- It asks the app for a lease when that line is dead.
- It does not ask when its site blocks do not work.
- The lease lasts 2 minutes, and the PC asks again all the time.
- The PC gives the lease back when its line works again.
- The app cuts `USB` when the PC does not ask.
- The app blocks `Wi-Fi` and `Bluetooth` all that time, at home and on trips.
- `UsbLease.kt` holds the rule, and counts from the phone's start, not by the clock.
- `UsbTether.kt` sets the block and cuts a live `USB` link.
- `phone_link/standin.sh` turns `USB` on, since only the shell can do that.
- It turns the phone's `Wi-Fi` off while `USB` runs.
- With `Wi-Fi` on, the PC gets no net from the phone.
- It turns `Wi-Fi` back on when `USB` ends.
- It sets `USB` up again when the PC gets no net from it.

`phone_link/other_dhcp.py` tells you when you need to set up a new box.

The PC tests all of this once, when it first finds the lead.
The PC writes what it found to `~/.local/state/usb-uplink.json`.
You can test it again.
You move that file and start `usb-uplink.service` again.

## The app has lost its role

The app needs the `Device Owner` role to hide other apps.
Android gives that role back only to a phone with no `Account` on it.
So a lost role must not turn focus mode off.
The phone runs the script `phone_link/standin.sh` in its place.

- The app still picks the apps to block, on each pass.
- The script blocks them with `pm suspend` and frees them again.
- The script also turns them off, so they leave the app list.
- The script leaves an app off if you turned it off before.
- The script puts the app back when you take it off.
- The script asks Android for the role when you drop an `Account`.
- Android gives the role back about a minute after you drop the last `Account`.
- The phone tells you when you can add an `Account` again.
- The app then hides the apps, and the script frees them and stops.

The app asks Android if the script blocks each app.
The app shows a red shield when the script missed one.
The app shows a sand glass while the script still works.

The PC starts the script each time it finds the phone.
The PC can use a lead or the phone link.
A new start of the phone ends the script.
Android still keeps each block, on Android 16 and on 17.
The script can not change a block until the PC finds the phone.
Until then, the phone keeps the same blocks at home and on trips.
The role leaves no such gap.

You can see what the script does:

```bash
adb shell sh /data/local/tmp/focus_standin.sh status
```

After a full wipe you turn on `USB debugging` and plug in a lead.
The PC then sends the app, and the app takes the role.
You must do this before you add an `Account`.

## Known gap

The DNS filter does not list `youtube.com` (`config_dnsblock.sh` has no
entry for it), and `private_dns_host` is empty. So a browser reaches YouTube
on the web **when away from home**.
At home and during curfew every browser is hidden, which is what closes it there.
