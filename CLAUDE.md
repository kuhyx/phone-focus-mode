# CLAUDE.md

Phone focus-mode tooling: bash enforcers/daemons, `focus_policy` (Python),
`android-guardian`, `mtk-root`, and the `focus-owner`
Flutter/Kotlin app (own suite: `flutter test` + `flutter analyze --fatal-infos`
inside `focus-owner/`; `test-changed` picks the part a change needs, `test` skips it). `phone_link/`: adb to the
Pixel from anywhere, no cable, no VPN (`docs/DOCS-phone-link.md`; deploy: `scripts/deploy_phone_link.sh`). When adb is
shut (a restart on mobile data), `~/.claude/scripts/phone_test.sh` tests an app without it.

## Commands

- run: `./run_phone.sh auto` | n/a: needs a connected phone; `--help` lists modes
- test: `scripts/test_changed.sh --all`
- nightly: `scripts/nightly.sh`
- test-changed: `scripts/test_changed.sh`
- lint: n/a: dropped (kuhy, 2026-11-27)
- coverage: `python3 -m pytest -q --cov --cov-branch --cov-report=xml`
- coverage-gaps: `coverage-gaps coverage.xml`
- deploy: `scripts/deploy_owner.sh` | focus-owner release build onto kuhy's app store (no phone attached), health = the store serves it
