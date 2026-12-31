#!/bin/bash

# ============================================================================
# Deploy the PC half of the phone link (docs/DOCS-phone-link.md): the user service
# phone-link.service and its site at https://phone.kuhy.duckdns.org. The phone
# half ships inside focus-owner (scripts/deploy_owner.sh).
#
# Runs from the live checkout (~/src/phone-focus-mode), which it fast-forwards
# first. Idempotent; `--check` runs the health check only. Exits non-zero
# unless the service runs, listens, and the public address answers.
# ============================================================================

set -euo pipefail

readonly LIVE_DIR="${PHONE_LINK_LIVE_DIR:-$HOME/src/phone-focus-mode}"
readonly SITE="$HOME/services/gitea/sites/phone.kuhy.duckdns.org.caddy"
readonly UNIT="phone-link.service"
readonly USB_UNIT="usb-uplink.service" # Internet over the phone's cable while the PC's own line is dead.
readonly URL="https://phone.kuhy.duckdns.org/link"

die() {
    echo "deploy_phone_link: $*" >&2
    exit 1
}

caddy() { docker exec gitea-caddy caddy "$@" --config /etc/caddy/Caddyfile >/dev/null 2>&1; }

publish_site() {
    cmp -s "$LIVE_DIR/systemd/phone-link.caddy" "$SITE" && return 0
    install -m 600 "$LIVE_DIR/systemd/phone-link.caddy" "$SITE"
    # A broken file would stop the next reload of every other site too.
    caddy validate || { rm -f "$SITE"; die "Caddy refuses the site"; }
    caddy reload || die "Caddy did not reload"
}

# How the PC uses the phone's USB network. Its metric beats a dead line's 100, and it has no IPv6, as the line has none:
# the hosts file blocks most sites for IPv4 only.
usb_network() {
    nmcli -t -f NAME connection show | grep -qx phone-usb || nmcli connection add type ethernet con-name phone-usb ifname '*' >/dev/null
    nmcli connection modify phone-usb match.driver cdc_ncm ipv4.route-metric 50 ipv4.dns-priority 50 \
        ipv6.method disabled connection.autoconnect-priority 10
}

health_check() {
    local status _
    systemctl --user is-active --quiet "$UNIT" || die "$UNIT is not active"
    systemctl --user is-active --quiet "$USB_UNIT" || die "$USB_UNIT is not active"
    # Unsigned but marked as the phone: the service itself must say 404. A
    # dead service gives 502, and a first certificate takes a few seconds.
    for _ in {1..20}; do
        status=$(curl -s -o /dev/null -m 5 -w '%{http_code}' --http1.1 \
            -H 'Connection: Upgrade' -H 'Upgrade: phone-link' \
            -H 'X-Why: deploy check' "$URL" || true)
        [[ $status == 404 ]] && return 0
        sleep 1
    done
    die "$URL answers ${status:-nothing}, want 404"
}

main() {
    if [[ ${1:-} != --check ]]; then
        git -C "$LIVE_DIR" pull --ff-only --quiet || die "pull of $LIVE_DIR failed"
        install -D -m 644 -t "$HOME/.config/systemd/user" "$LIVE_DIR/systemd/$UNIT" "$LIVE_DIR/systemd/$USB_UNIT"
        # The service and the phone share one key; the first run makes it.
        (cd "$LIVE_DIR" && /usr/bin/python3 -m phone_link.key) || die "the link key is not shared"
        systemctl --user daemon-reload
        systemctl --user enable --quiet "$UNIT"
        systemctl --user restart "$UNIT"
        systemctl --user enable --quiet "$USB_UNIT"
        usb_network || die "NetworkManager refuses the USB network"
        systemctl --user restart "$USB_UNIT" # In the middle of its test, it cleans up and starts again.
        publish_site
    fi
    health_check
    echo "deploy_phone_link: ok, phone $(adb devices | grep -Eq '^23181JEGR08034(:[0-9]+)?[[:space:]]+device$' && echo reachable || echo 'not reachable yet: journalctl --user -u phone-link -n 20')"
}

main "$@"
