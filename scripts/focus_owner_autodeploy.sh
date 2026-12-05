#!/bin/bash
# ============================================================================
# focus-owner-autodeploy: one-shot install of focus-owner with the VPN
# self-heal minute check (phone-focus-mode a8c4379, VpnCheckAlarm) as soon as
# the Pixel is reachable over adb, then verify it and disable its own timer.
# Runs from systemd (focus-owner-autodeploy.timer), independent of any Claude
# session. Written 2026-12-05. The unit runs ~/.local/bin/focus-owner-autodeploy.sh,
# a symlink to this file.
#
# Each tick (every 3 min):
#   phone away                 -> exit, next tick
#   not yet deployed by us     -> scripts/deploy_owner.sh (pull, release build,
#                                 adb install -r, versionCode rose, still DO);
#                                 a failure other than "phone away/leased"
#                                 waits 30 min before the next try (builds are
#                                 heavy) and notifies
#   deployed                   -> verify: the new "vpn check:" log line, still
#                                 device owner, VPN connected+validated; write
#                                 the report, notify, disable the timer
# State, log and report: ~/.local/state/focus-owner-autodeploy/
# ============================================================================
set -uo pipefail
export PATH="$HOME/.local/bin:/usr/local/bin:/usr/bin:/bin:/usr/lib/jvm/default/bin"

readonly SERIAL=23181JEGR08034
readonly PKG=com.kuhy.focus_owner
readonly REPO="$HOME/src/phone-focus-mode"
readonly STATE="$HOME/.local/state/focus-owner-autodeploy"
readonly LOG="$STATE/log.txt"
readonly REPORT="$STATE/report.txt"
readonly FAIL_BACKOFF_S=1800
readonly VERIFY_WAIT_S=420

mkdir -p "$STATE"
exec 9>"$STATE/lock"
flock -n 9 || exit 0

log() { echo "$(date '+%F %T') $*" >>"$LOG"; }
notify() { notify-send -a "focus-owner autodeploy" "focus-owner autodeploy" "$1" 2>/dev/null || true; }
a() { adb -s "$SERIAL" "$@"; }

finish() {
    log "finished: $1"
    notify "$1"
    systemctl --user disable --now focus-owner-autodeploy.timer >>"$LOG" 2>&1
    exit 0
}

[[ "$(a get-state 2>/dev/null)" == device ]] || exit 0

if [[ ! -f "$STATE/deployed" ]]; then
    last_fail=$(cat "$STATE/last_fail" 2>/dev/null || echo 0)
    (( $(date +%s) - last_fail >= FAIL_BACKOFF_S )) || exit 0
    log "phone reachable: deploying"
    rc=0
    "$REPO/scripts/deploy_owner.sh" >>"$LOG" 2>&1 || rc=$?
    if (( rc == 0 )); then
        date +%s >"$STATE/deployed"
        log "deploy ok"
    elif (( rc == 30 || rc == 40 )); then
        log "deploy deferred (rc=$rc: phone gone or leased by another session)"
        exit 0
    else
        date +%s >"$STATE/last_fail"
        log "deploy FAILED rc=$rc; retry in $((FAIL_BACKOFF_S / 60)) min"
        notify "Deploy failed (rc=$rc), retrying in 30 min. Log: $LOG"
        exit 0
    fi
fi

# Verify. The new build logs "vpn check:" (the old one "vpn route check:")
# on every pass, including the one MY_PACKAGE_REPLACED triggers at install.
deadline=$(( $(date +%s) + VERIFY_WAIT_S ))
checks=""
while (( $(date +%s) < deadline )); do
    [[ "$(a get-state 2>/dev/null)" == device ]] || exit 0 # unplugged: verify next tick
    checks=$(a logcat -d -v time -s FocusOwner 2>/dev/null | grep -E "vpn check:|VPN (DEAD|HUNG|down)" | tail -10)
    [[ -n "$checks" ]] && break
    sleep 20
done

owner=$(a shell dpm list-owners 2>/dev/null | grep -c "$PKG")
version=$(a shell dumpsys package "$PKG" 2>/dev/null | sed -n 's/.*versionCode=\([0-9]*\).*/\1/p' | head -1)
vpn=$(a exec-out dumpsys connectivity 2>/dev/null | grep -m1 "VPN CONNECTED")
validated=no
[[ "$vpn" == *IS_VALIDATED* ]] && validated=yes
rule=$(a shell 'ip rule | grep -m1 "oif tun0"' 2>/dev/null)
alarm=$(a exec-out dumpsys alarm 2>/dev/null | grep -B1 -A3 "$PKG" | head -20)

{
    echo "focus-owner autodeploy report $(date '+%F %T')"
    echo "versionCode: ${version:-?}   device owner: $([[ $owner -gt 0 ]] && echo yes || echo NO)"
    echo "VPN connected: $([[ -n $vpn ]] && echo yes || echo NO)   validated: $validated"
    echo "tun0 rule: ${rule:-none}"
    echo "--- healer log lines ---"
    echo "${checks:-NONE within ${VERIFY_WAIT_S}s}"
    echo "--- focus_owner alarms ---"
    echo "$alarm"
} >"$REPORT"
log "report written: $REPORT"

if [[ -n "$checks" && $owner -gt 0 && -n "$vpn" ]]; then
    finish "Installed v$version with the VPN self-heal; healer running, VPN up (validated: $validated). Report: $REPORT"
fi
# Installed but not confirmed: retry verification on later ticks (no rebuild),
# give up after 2 h so the timer never runs forever.
first=$(cat "$STATE/deployed")
if (( $(date +%s) - first > 7200 )); then
    finish "Installed v${version:-?} but could NOT confirm the healer/VPN after 2 h. See $REPORT"
fi
log "verification incomplete; retrying next tick"
