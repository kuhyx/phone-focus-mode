#!/bin/bash

# ============================================================================
# Deploy focus-owner (com.kuhy.focus_owner, the Device Owner on the Pixel 6a)
# for real: the repo's `- deploy:` command (CLAUDE.md).
#
#   1. `git pull --ff-only` the live checkout (~/src/phone-focus-mode): the
#      focus-mode whitelist phone_deploy reads lives there, and a dirty tree
#      fails the run instead of being built;
#   2. release build onto kuhy's app store via ~/.claude/scripts/phone_deploy.sh,
#      which checks that the store serves it. The phone installs it from there
#      as an update, so none has to be attached and the app stays device owner.
#      Any failure exits non-zero with phone_deploy's code (48: the store failed).
#
# The release key is gitignored; a missing key.properties is a hard stop (a
# debug-signed build cannot replace a device owner without a factory reset).
# Env overrides (tests): FOCUS_OWNER_LIVE_DIR, PHONE_DEPLOY.
# ============================================================================

set -euo pipefail

readonly PKG="com.kuhy.focus_owner"
readonly LIVE_DIR="${FOCUS_OWNER_LIVE_DIR:-$HOME/src/phone-focus-mode}"
readonly PHONE_DEPLOY="${PHONE_DEPLOY:-$HOME/.claude/scripts/phone_deploy.sh}"
readonly APP_DIR="$LIVE_DIR/focus-owner"

die() {
    local code="$1"
    shift
    echo "deploy_owner: $*" >&2
    exit "$code"
}

main() {
    # pull --ff-only alone tolerates a dirty tree that does not conflict, and
    # would then build kuhy's uncommitted edits: refuse tracked changes first.
    [[ -z "$(git -C "$LIVE_DIR" status --porcelain --untracked-files=no)" ]] \
        || die 1 "$LIVE_DIR has uncommitted changes"
    git -C "$LIVE_DIR" pull --ff-only --quiet || die 1 "pull of $LIVE_DIR failed (diverged?)"
    [[ -f "$APP_DIR/android/key.properties" ]] \
        || die 36 "missing $APP_DIR/android/key.properties (copy ~/src/todo/android/key.properties)"

    local rc=0
    "$PHONE_DEPLOY" "$APP_DIR" --release || rc=$?
    (( rc == 0 )) || die "$rc" "phone_deploy failed (exit $rc)"
    echo "deploy_owner: ok $PKG on the app store @ $(git -C "$LIVE_DIR" rev-parse --short HEAD)"
}

main "$@"
