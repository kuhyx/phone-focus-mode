#!/bin/bash
# scripts/test_changed.sh: a focus-owner change runs only the suite that reads it.
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
fails=0

export CALLS="$tmp/calls" PATH="$tmp/bin:$PATH"
export GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_SYSTEM=/dev/null
kt=focus-owner/android/app/src
mkdir -p "$tmp/bin" "$tmp/repo/scripts" "$tmp/repo/focus-owner/lib" "$tmp/repo/$kt"/{main,test}/kotlin
printf '#!/bin/bash\necho "flutter $*" >>"$CALLS"\nexit "${FLUTTER_RC:-0}"\n' >"$tmp/bin/flutter"
printf '#!/bin/bash\necho "gradlew $*" >>"$CALLS"\n' >"$tmp/repo/focus-owner/android/gradlew"
chmod +x "$tmp/bin/flutter" "$tmp/repo/focus-owner/android/gradlew"
cp "$root/scripts/test_changed.sh" "$tmp/repo/scripts/"
cd "$tmp/repo"
touch focus-owner/lib/a.dart "$kt"/main/kotlin/{Core,Service}.kt "$kt/test/kotlin/CoreTest.kt"
git init -q
git add -A
git -c user.name=t -c user.email=t@t commit -qm base

# check NAME CHANGED_FILE WANTED_CALLS [WANTED_RC]
check() {
    local rc=0
    git checkout -q .
    : >"$CALLS"
    echo "// changed" >>"$2"
    bash scripts/test_changed.sh >/dev/null 2>&1 || rc=$?
    if [[ "$(<"$CALLS")" == "$3" && $rc -eq ${4:-0} ]]; then echo "ok $1"
    else echo "FAIL $1: rc=$rc calls: $(<"$CALLS")"; fails=1; fi
}

core='gradlew :app:testDebugUnitTest --tests *.CoreTest --console=plain'
check "Kotlin with a test runs that test" "$kt/main/kotlin/Core.kt" "$core"
check "a Kotlin test runs itself" "$kt/test/kotlin/CoreTest.kt" "$core"
check "Kotlin without a test runs no suite" "$kt/main/kotlin/Service.kt" ""
check "Dart runs the Flutter suite" focus-owner/lib/a.dart "flutter test"
FLUTTER_RC=75 check "a queued build keeps its exit code" focus-owner/lib/a.dart "flutter test" 75
exit "$fails"
