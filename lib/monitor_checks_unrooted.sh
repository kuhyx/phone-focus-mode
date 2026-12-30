#!/usr/bin/env bash
# lib/monitor_checks_unrooted.sh — the check set for a phone without root
# (the Pixel 6a: stock, locked, Device Owner = com.kuhy.focus_owner).
#
# Hard rule: every probe here is a READ through the plain `adb shell`
# (dpm list-owners, pm list packages, settings get, dumpsys, df, pgrep). Nothing
# here may call pm install/disable, settings put, dpm set-*, am or su; the
# unrooted tests assert that against a log of every adb call.
#
# The rooted checks (daemons, hosts, iptables, launcher, boot script) read
# paths that only exist under Magisk. On an unrooted phone they are reported
# as "skipped", never "error", so a healthy phone exits 0.
#
# Sourced by monitor.sh, which defines _mon_check, _trim_output and
# _safe_adb_root_output. adb_cmd comes from adb_common.sh.

readonly _MONITOR_OWNER_PACKAGE="com.kuhy.focus_owner"
readonly _MONITOR_ROOT_ONLY_CHECKS="focus_daemon hosts_enforcer dns_enforcer launcher_enforcer hosts_integrity dns_enforcement launcher_state companion_app boot_persistence"

# Root unless adb_detect_root said otherwise, so callers that never ran the
# detection (the rooted test harness, older entry points) keep the old path.
_mon_has_root() {
    [[ "${ADB_HAS_ROOT:-1}" == "1" ]]
}

# Output of one read-only probe, through su when rooted, else the plain shell.
_safe_adb_read_output() {
    if _mon_has_root; then
        _safe_adb_root_output "$@"
    else
        adb_cmd shell "$*" 2>/dev/null || true
    fi
}

# A factory reset gives the phone a new Android ID, and nothing else does. The
# Device Owner and the VPN pin are no sign of one: focus mode can lose the role
# and go on (phone_link/standin.sh). Nor is the app: the phone link puts it back.
# Without a backup, or without an answer, there is nothing to compare.
_monitor_check_format_indicators_unrooted() {
    local saved="" now=""

    saved="$(sed -n 's/^android_id=//p' "${PHONE_BACKUP_ROOT}/$(adb_device_id)/latest/settings-secure.txt" 2>/dev/null || true)"
    now="$(_trim_output "$(adb_cmd shell settings get secure android_id 2>/dev/null || true)")"
    [[ -n "${saved}" && "${now}" =~ ^[0-9a-f]+$ && "${now}" != "${saved}" ]] || return 0
    printf 'The Android ID of the last backup\n'
}

_unrooted_has_package() {
    adb_cmd shell pm list packages "$1" 2>/dev/null | tr -d '\r' | grep -qxF "package:$1"
}

_check_device_owner() {
    local outfile="$1" owners=""

    owners="$(adb_cmd shell dpm list-owners 2>/dev/null | tr -d '\r' || true)"
    if grep -q "${_MONITOR_OWNER_PACKAGE}/.*DeviceOwner" <<<"${owners}"; then
        _mon_check "device_owner" "ok" "dpm list-owners" "Device Owner is ${_MONITOR_OWNER_PACKAGE}" "false" >>"${outfile}"
    elif adb_cmd shell "pgrep -f '[f]ocus_standin.sh run'" >/dev/null 2>&1; then
        _mon_check "device_owner" "warn" "dpm list-owners" \
            "No Device Owner; the stand-in blocks the apps until ${_MONITOR_OWNER_PACKAGE} has the role back" "false" >>"${outfile}"
    else
        _mon_check "device_owner" "error" "dpm list-owners" \
            "Device Owner is NOT ${_MONITOR_OWNER_PACKAGE}: $(_trim_output "${owners}")" "false" >>"${outfile}"
    fi
}

_check_owner_app() {
    local outfile="$1"

    if _unrooted_has_package "${_MONITOR_OWNER_PACKAGE}"; then
        _mon_check "focus_owner_app" "ok" "pm list packages" "${_MONITOR_OWNER_PACKAGE} installed" "false" >>"${outfile}"
    else
        _mon_check "focus_owner_app" "error" "pm list packages" "${_MONITOR_OWNER_PACKAGE} is NOT installed" "false" >>"${outfile}"
    fi
}

_check_dns_filter() {
    local outfile="$1" pinned=""

    pinned="$(_trim_output "$(adb_cmd shell settings get secure always_on_vpn_app 2>/dev/null || true)")"
    if [[ "${pinned}" == "${_MONITOR_OWNER_PACKAGE}" ]]; then
        _mon_check "dns_filter" "ok" "settings get secure always_on_vpn_app" "DNS filter VPN pinned: ${pinned}" "false" >>"${outfile}"
    else
        _mon_check "dns_filter" "warn" "settings get secure always_on_vpn_app" "DNS filter VPN is NOT pinned (always-on VPN: ${pinned:-none})" "false" >>"${outfile}"
    fi
}

_check_private_dns() {
    local outfile="$1" mode=""

    mode="$(_trim_output "$(adb_cmd shell settings get global private_dns_mode 2>/dev/null || true)")"
    if [[ -n "${mode}" ]]; then
        _mon_check "private_dns" "ok" "settings get global private_dns_mode" "Private DNS mode: ${mode}" "false" >>"${outfile}"
    else
        _mon_check "private_dns" "warn" "settings get global private_dns_mode" "Private DNS mode unavailable" "false" >>"${outfile}"
    fi
}

_check_root_only_skipped() {
    local outfile="$1" name=""

    for name in ${_MONITOR_ROOT_ONLY_CHECKS}; do
        _mon_check "${name}" "skipped" "needs root" "Root-only check; this phone is unrooted" "false" >>"${outfile}"
    done
}

_monitor_collect_unrooted() {
    local outfile="$1"

    _check_format_indicators "${outfile}"
    _check_battery "${outfile}"
    _check_storage "${outfile}"
    _check_device_owner "${outfile}"
    _check_owner_app "${outfile}"
    _check_dns_filter "${outfile}"
    _check_private_dns "${outfile}"
    _check_root_only_skipped "${outfile}"
}
