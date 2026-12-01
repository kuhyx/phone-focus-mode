# Task: Verify & Deploy `focus-owner` LOCKDOWN_WHITELIST Fix on Pixel 6a

## Context
Commit `20c6db4` added 15 productive/utility packages (`com.kuhy.workout_app`, `com.kuhy.diet_guard_app`, `com.kuhy.book_guard_app`, `com.kuhy.leetcode_guard`, `com.leetcode.android`, `com.kuhy.tutor`, `com.kuhy.habit_stack`, `com.kuhy.daily_limits`, `com.kuhy.home_guard`, `com.ichi2.anki`, `com.google.android.calendar`, `com.sosauce.cutecalc`, `com.kuhy.tunedeck`, `com.metrolist.music`, `com.kuhy.workout_app.sandbox`) to `LOCKDOWN_WHITELIST` in `config_whitelist.sh` and exported a redacted `focus-owner/assets/policy.json`.

## Verification & Fix Instructions
1. **Re-export unredacted policy.json with local `config_secrets.sh`:**
   - Ensure `config_secrets.sh` exists in the repo root (with `HOME_LAT` and `HOME_LON`), then run `python3 -m focus_policy.export -o focus-owner/assets/policy.json` so `home.latitude` and `home.longitude` are populated in the local asset before building (never commit coordinates; keep `policy_decisions_test.dart` passing on committed files).
2. **Build & install with the canonical `kuhy` release key (`SHA-256: 9dcc2e6c053c44bb0507903b9dd351015ea7d4315b6ee6c853dd8d807b98f846`):**
   - Run `focus-owner/scripts/build_apk.sh` (all steps: `prep dart jvm r8 apk`) and confirm `OK ... app-release.apk (..., signer kuhy, versionCode ...)`.
   - Deploy with `adb install -r focus-owner/build/app/outputs/flutter-apk/app-release.apk` (NEVER `uninstall` or `pm clear`).
3. **Verify on the Pixel 6a (`23181JEGR08034`):**
   - Run full test suites:
     - `python -m pytest tests focus_policy rethink_rules -q`
     - `cd focus-owner && flutter analyze --fatal-infos && flutter test`
   - On the device, trigger an enforcement pass (`adb shell am start -n com.kuhy.focus_owner/.MainActivity`), inspect `adb exec-out screencap -p` and `dumpsys package` / `pm list packages -e` to verify:
     1. All newly whitelisted apps remain enabled/unhidden even during `WORKDAY_LOCKDOWN` (`LockdownSignalReceiver` test or real lockdown state).
     2. `LOCKDOWN_UNKNOWN` / `AT_HOME` / `AWAY` geofence transitions work as expected with the real `config_secrets.sh` coordinates.
   - If any test, build check, or on-device behavior fails, diagnose the root cause, fix it, re-verify on-device, and commit/push the clean fix (with redacted `policy.json`).
