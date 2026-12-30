#!/usr/bin/env bash
# lib/tests/monitor_cases_unrooted.sh — assertions for the unrooted check set
# (monitor_checks_unrooted.sh): the Pixel 6a has no `su`, so every probe must
# go through the plain `adb shell`, read-only, and root-only checks must read
# "skipped" rather than "error".
#
# Sourced by test_monitor.sh after monitor_harness.sh. The harness mocks
# adb_root_shell; this file adds an adb_cmd mock that logs every call, so the
# read-only rule is asserted against what was actually sent.
set -euo pipefail

readonly _UR_LOG="${TEST_TMPDIR}/unrooted_calls"
readonly _UR_ROOT_LOG="${TEST_TMPDIR}/unrooted_root_calls"

PHONE_BACKUP_ROOT="${TEST_TMPDIR}/unrooted_backups"
mkdir -p "${PHONE_BACKUP_ROOT}/PIXEL/latest"
printf 'android_id=0123456789abcdef\n' >"${PHONE_BACKUP_ROOT}/PIXEL/latest/settings-secure.txt"
adb_device_id() { printf 'PIXEL\n'; }

# Every root-shell call in unrooted mode is a bug; record it instead of
# answering, so the test can assert the log stays empty.
_ur_root_guard() {
    printf '%s\n' "$*" >>"${_UR_ROOT_LOG}"
    return 1
}

adb_cmd() {
    local args="$*"
    printf '%s\n' "${args}" >>"${_UR_LOG}"
    case "${args}" in
        'shell settings get secure android_id') _dev_emit android_id ;;
        "shell pgrep -f '[f]ocus_standin.sh run'") [[ -f "${DEV}/standin" ]] ;;
        *'dumpsys battery'*'level:'*) _dev_emit battery_level ;;
        *'dumpsys battery'*'health:'*) _dev_emit battery_health ;;
        *'dumpsys battery'*'temperature:'*) _dev_emit battery_temp ;;
        *'df /sdcard'*) _dev_emit df_sdcard ;;
        'shell dpm list-owners') _dev_emit owners ;;
        'shell pm list packages com.kuhy.focus_owner') _dev_emit pkg_focus_owner ;;
        'shell settings get secure always_on_vpn_app') _dev_emit always_on_vpn ;;
        'shell settings get global private_dns_mode') _dev_emit private_dns_mode ;;
        *) return 1 ;;
    esac
}

_ur_seed_healthy() {
    _dev_reset
    : >"${_UR_LOG}"
    : >"${_UR_ROOT_LOG}"
    _dev_set battery_level 41
    _dev_set android_id $'0123456789abcdef\r'
    _dev_set df_sdcard 23176004
    _dev_set owners $'User 0: admin=com.kuhy.focus_owner/.FocusDeviceAdminReceiver,DeviceOwner\r'
    _dev_set pkg_focus_owner $'package:com.kuhy.focus_owner\r'
    _dev_set always_on_vpn $'com.kuhy.focus_owner\r'
    _dev_set private_dns_mode 'opportunistic'
}

# _ur_status <report> <check> — the status of one named check in a report.
_ur_status() {
    grep -o "\"check\":\"$2\",\"status\":\"[a-z]*\"" "$1" | sed 's/.*"status":"//; s/"$//'
}

export ADB_HAS_ROOT=0
eval "_ur_saved_root_shell() $(declare -f adb_root_shell | tail -n +2)"
eval "adb_root_shell() $(declare -f _ur_root_guard | tail -n +2)"

# --- healthy unrooted phone -------------------------------------------------

_ur_seed_healthy
UR_SNAP="${TEST_TMPDIR}/unrooted_snap"
monitor_collect_snapshot "${UR_SNAP}"
UR_REPORT="${UR_SNAP}/report.json"

for name in format_indicators battery storage device_owner focus_owner_app dns_filter private_dns; do
    _t_eq "ok" "$(_ur_status "${UR_REPORT}" "${name}")" "unrooted: ${name} is ok on a healthy phone"
done
for name in focus_daemon hosts_enforcer dns_enforcer launcher_enforcer hosts_integrity \
    dns_enforcement launcher_state companion_app boot_persistence; do
    _t_eq "skipped" "$(_ur_status "${UR_REPORT}" "${name}")" "unrooted: root-only ${name} is skipped"
done

if grep -q '"status":"error"\|"status":"fatal"' "${UR_REPORT}"; then
    _t_fail "unrooted: a healthy phone report has an error/fatal check"
else
    _t_pass "unrooted: a healthy phone report has no error/fatal check"
fi
if monitor_severity_exit "${UR_SNAP}"; then
    _t_pass "unrooted: severity_exit is 0 on a healthy phone"
else
    _t_fail "unrooted: severity_exit should be 0 on a healthy phone"
fi
_t_eq "0" "$(wc -l <"${_UR_ROOT_LOG}")" "unrooted: no probe went through the root shell"

# The hard rule: read-only `adb shell` only. Anything outside this allowlist
# (pm install/disable, settings put, dpm set-*, am, su, push) is a write.
_ur_allowed='^shell (dpm list-owners|pm list packages [a-z._]+|settings get (global|secure) [a-z_]+|dumpsys battery .*|df /sdcard.*)$'
if grep -vE "${_ur_allowed}" "${_UR_LOG}" | grep -q .; then
    _t_fail "unrooted: non-allowlisted adb calls: $(grep -vE "${_ur_allowed}" "${_UR_LOG}" | tr '\n' ';')"
else
    _t_pass "unrooted: every adb call is a read-only probe"
fi

# --- drift on an unrooted phone ---------------------------------------------

_ur_seed_healthy
_dev_set owners 'No owners have been set.'
UR_SNAP2="${TEST_TMPDIR}/unrooted_snap2"
monitor_collect_snapshot "${UR_SNAP2}"
_t_eq "error" "$(_ur_status "${UR_SNAP2}/report.json" device_owner)" \
    "unrooted: a lost Device Owner is an error"
_dev_set standin 10862
_check_device_owner "${TEST_TMPDIR}/unrooted_standin"
_t_eq "warn" "$(_ur_status "${TEST_TMPDIR}/unrooted_standin" device_owner)" \
    "unrooted: a lost Device Owner is a warning while the stand-in runs"

_ur_seed_healthy
rm -f "${DEV}/pkg_focus_owner" "${DEV}/always_on_vpn" "${DEV}/private_dns_mode"
UR_SNAP3="${TEST_TMPDIR}/unrooted_snap3"
monitor_collect_snapshot "${UR_SNAP3}"
_t_eq "error" "$(_ur_status "${UR_SNAP3}/report.json" focus_owner_app)" \
    "unrooted: a missing focus_owner app is an error"
_t_eq "warn" "$(_ur_status "${UR_SNAP3}/report.json" dns_filter)" \
    "unrooted: an unpinned DNS filter VPN is a warning"
_t_eq "warn" "$(_ur_status "${UR_SNAP3}/report.json" private_dns)" \
    "unrooted: an unreadable private DNS mode is a warning"

# --- the sign of a factory reset --------------------------------------------

_ur_formatted() { monitor_is_formatted && echo yes || echo no; }

_ur_seed_healthy
_dev_set owners 'No owners'
rm -f "${DEV}/pkg_focus_owner" "${DEV}/always_on_vpn"
_t_eq "no" "$(_ur_formatted)" "unrooted: no role, no app and no VPN pin is no factory reset"
_dev_set android_id 'fedcba9876543210'
_t_eq "yes" "$(_ur_formatted)" "unrooted: another Android ID than in the last backup is one"
_dev_set android_id 'null'
_t_eq "no" "$(_ur_formatted)" "unrooted: no answer about the Android ID is none"
_dev_set android_id 'fedcba9876543210'
_t_eq "no" "$(PHONE_BACKUP_ROOT=/nonexistent _ur_formatted)" "unrooted: without a backup there is nothing to compare"
_t_eq "0" "$(wc -l <"${_UR_ROOT_LOG}")" "unrooted: format check never uses the root shell"

# Restore the rooted mock for anything sourced after this file; an unset
# ADB_HAS_ROOT means rooted.
unset ADB_HAS_ROOT
eval "adb_root_shell() $(declare -f _ur_saved_root_shell | tail -n +2)"
