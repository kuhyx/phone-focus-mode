# `phone-focus-mode` guards your focus on an Android phone

This repo guards your focus on an Android phone, based on its GPS place.
Shell jobs that stay up do the work, and `Magisk` backs them.
They block apps that pull you off task.
They hold a `hosts` block list in force.
They hold a curfew at night.
They gate `tethering`, the share of the phone's net.
The phone's place, at home or not, drives all of it.
We took this repo out of the big `testsAndMisc` repo, with its git log.

This repo holds each change that lands on the phone.
We brought `android-guardian`, `mtk-root`, and `focus-owner` in as git `subtrees`.
We kept their git logs too.
Then we wiped their own repos.
So one commit can change the rules and the phone code that reads them.
So no change has to line up commits in two repos.

```
*.sh              the enforcers, daemons and ctl_* subcommands
lib/              the libraries they source, split under a 250-line cap
lib/tests/        35 shell suites
focus_policy/     the Python half: parses config.sh into a typed policy and
                  exports the JSON asset that focus-owner consumes
phone_link/       the PC half of adb with no cable, see docs/DOCS-phone-link.md
tests/            Python tests, plus mutation fixtures for the shell suites
focus_status_app/ the on-phone status app
docs/             design notes and policy lists

focus-owner/      the Device-Owner enforcer (Flutter + Kotlin), which consumes
                  focus_policy's exported policy.json
android-guardian/ an independent Magisk module for hosts/app blocking
mtk-root/         the MT6765 rooting toolkit that puts Magisk on the device
```

## The tool reads a phone with no root

- The `Pixel 6a` (`23181JEGR08034`) runs the stock build.
- The phone keeps its `bootloader` locked.
- `com.kuhy.focus_owner` holds the `Device Owner` role.
- We do not root this phone.
- `run_phone.sh` sees that the phone lacks `su`.
- Then it picks a mode that just reads.
- It only runs `adb shell` reads and `adb pull`.
- It never writes data to the phone.

```bash
./run_phone.sh enroll
./run_phone.sh monitor
./run_phone.sh backup
./run_phone.sh auto
```

- You run `enroll` once, and again after each `OTA`.
- Each `OTA` gives the build a new `fingerprint`.
- `monitor` checks the charge, the free space, and the `Device Owner`.
- It also checks `focus_owner`, the `DNS filter` pin, and the `private DNS`.
- `backup` writes each copy to `~/data/phone_backups/<serial>/history/<ts>/`.
- The `latest` link marks the last copy.
- `phone-auto-sync.timer` runs `auto` each 30 minutes.

- `monitor` marks the checks that need root as `skipped`, not `error`.
- Those checks test the shell jobs, `hosts`, `iptables`, `launcher`, and boot script.
- So a sound phone gives exit code 0.
- `backup` takes the same set of data as `phone_backup.sh`.
- That set holds the app lists.
- It holds each `APK` that did not ship with the phone.
- It also holds the shared files, the `settings`, and the `Device Owner` file.
- It holds `RESTORE-BY-HAND.md` too.
- The tool moves `latest` only after a pass of `verify_backup`.
- Each file that stays the same in `history/` gets a hard link.
- So each day's copy costs just the space of what changed.
- The tool keeps 30 days of copies.
- Just the last copy keeps its `APK` files.
- The tool skips the songs in `Music/tunedeck*`.
- It writes their names to `music-names.txt`.
- Without root, the tool cannot reach the private data of an app.
- `auto` makes a backup at most once per `BACKUP_AUTO_INTERVAL_SECS`, set to 24 hours.
- Each run of `auto` also calls `monitor`.
- The phone link adds `:15555` to the name of the phone.
- `auto` drops that part, so it knows the phone.
- On the link, `auto` makes a backup just when the phone has `Wi-Fi`.
- A full wipe gives the phone a new `android_id`.
- Each backup holds the `android_id` of its time.
- If the phone has a new one, the tool calls it a wipe.
- Then it warns you and ends with exit code 2.
- The phone can lose the `Device Owner` role and still get backups.
- `fresh-phone` and `doctor` write to the phone, so they still need root.

## You keep your home place out of git

`config_secrets.sh` holds `HOME_LAT` and `HOME_LON`.
You **never commit** that file.
`config.sh` does its job without that file.
So a fresh repo copy can still load it with `source`.
Until you add that file, the guard scripts treat the phone as "not home".

## These steps run the tests

This PC runs `scripts/nightly.sh` each night.
That script hides `adb` and the network from the tests.

```bash
python -m pytest tests focus_policy -q
for t in lib/tests/test_*.sh; do bash "$t"; done
```

You can run both sets with no device and no `config_secrets.sh`.
The test sets pin their own GPS place.
A note in `lib/tests/ctl_libs_harness.sh` tells you why.

**We know of one gap:** `lib/tests/test_magisk_service.sh` hangs and never ends its run.
It hung the same way in the big repo.
That repo did not run it.
So `scripts/nightly.sh` skips it by name.
The script does not fake a pass for it.

Each of the `subtrees` has its own test sets.
The night script runs those sets too.
The root `glob` lines fit none of their file trees.

```bash
for t in android-guardian/tests/*.sh; do bash "$t"; done
./mtk-root/lib/tests/run_all.sh
cd focus-owner && flutter analyze --fatal-infos && flutter test
```
