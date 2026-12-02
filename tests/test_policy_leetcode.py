"""Gate: the LeetCode app is visible by day and in lockdown, hidden at night.

kuhy allowed it on 2026-11-27 ("Always. It is the app the lock wants you to
use."): the leetcode-guard phone app opens a lock problem in it. On 2026-12-02
it moved into LOCKDOWN_WHITELIST with the other productive apps; night stays shut.
"""

from __future__ import annotations

import json
import pathlib

REPO_ROOT = pathlib.Path(__file__).resolve().parent.parent
POLICY = REPO_ROOT / "focus-owner" / "assets" / "policy.json"
PKG = "com.leetcode.android"


def _policy() -> dict[str, list[str]]:
    return json.loads(POLICY.read_text(encoding="utf-8"))


def test_leetcode_allowed_by_day_and_in_lockdown() -> None:
    policy = _policy()
    assert PKG in policy["allowed_packages"]
    assert PKG in policy["lockdown_allowed_packages"]


def test_leetcode_hidden_at_night() -> None:
    assert PKG not in _policy()["night_allowed_packages"]
