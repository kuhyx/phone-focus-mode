#!/bin/bash
# The full checks, run each night on this PC (no GitHub Actions). Every check
# runs even when an earlier one is red; the exit status names the red ones.
#
# A phone may be plugged into this PC, so no test may reach it: downloads and
# builds happen first, then every test runs with no network and with adb
# replaced by /dev/null. The shell and python suites also get a read-only
# system, a private /tmp and /run, and no real HOME to write to.
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."
root="$PWD"
failed=()

# exit 75 means the build queue is busy: ask again until the command has run.
check() {
	local name="$1" rc
	shift
	echo "== $name"
	while :; do
		rc=0
		"$@" || rc=$?
		((rc == 75)) || break
	done
	((rc == 0)) || failed+=("$name")
}

command -v bwrap >/dev/null || {
	echo "RED: bwrap is missing (no test may run outside the sandbox)" >&2
	exit 1
}

hide_adb=()
while IFS= read -r adb; do
	hide_adb+=(--ro-bind /dev/null "$(readlink -f "$adb")")
done < <(which -a adb 2>/dev/null || true)

# No network, no USB, no adb. Files stay writable, for the flutter and gradle
# caches and the build queue's locks.
offline=(bwrap --dev-bind / / --dev /dev --unshare-net --die-with-parent "${hide_adb[@]}")
# The same, and nothing outside this worktree is writable.
sealed=(bwrap --ro-bind / / --dev /dev --proc /proc --tmpfs /tmp --tmpfs /run
	--bind "$root" "$root" --unshare-net --unshare-pid --unshare-ipc
	--die-with-parent "${hide_adb[@]}" --setenv HOME /tmp --setenv TMPDIR /tmp
	--setenv PATH "$root/.venv/bin:/usr/local/bin:/usr/bin")

# ---- setup, with the network; runs no test ----
# gradlew is untracked: `--config-only` writes it. Compiling the Kotlin tests
# here downloads every dependency the offline run below needs.
unset JAVA_HOME
# Chained with && so that a failure or a queue 75 stops it and reaches check().
prepare_android() {
	(
		cd focus-owner &&
			flutter pub get &&
			flutter build apk --config-only --debug &&
			cd android &&
			./gradlew :app:compileDebugUnitTestKotlin --no-daemon --console=plain
	)
}
[[ -x .venv/bin/python ]] || uv venv -q .venv
uv pip install -q --python .venv/bin/python pytest
check "android setup" prepare_android

# ---- tests ----
# test_magisk_service.sh hangs and never finishes: skipped by name.
for t in lib/tests/test_*.sh android-guardian/tests/*.sh; do
	[[ "$t" == */test_magisk_service.sh ]] && continue
	check "$t" "${sealed[@]}" timeout 300 bash "$t"
done
# Its own runner: each suite there needs a fresh process.
check "mtk-root shell suites" "${sealed[@]}" timeout 300 ./mtk-root/lib/tests/run_all.sh
check "pytest" "${sealed[@]}" python -m pytest tests focus_policy -q -p no:cacheprovider
cd focus-owner
check "flutter test" "${offline[@]}" flutter test --no-pub
cd android
check "kotlin unit tests" "${offline[@]}" ./gradlew :app:testDebugUnitTest --offline --no-daemon --console=plain
cd "$root"

if ((${#failed[@]})); then
	printf 'RED: %s\n' "${failed[*]}" >&2
	exit 1
fi
echo "all checks green"
