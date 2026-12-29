"""Food delivery apps are uninstalled on sight; nothing he uses may be on that list."""

from __future__ import annotations

from pathlib import Path

from focus_policy.banned import BANNED_PACKAGES
from focus_policy.export import policy_to_dict
from focus_policy.loader import load_policy

CONFIG = Path(__file__).resolve().parent.parent / "config.sh"


def test_no_app_of_the_whitelist_is_banned(tmp_path: Path) -> None:
    secrets = tmp_path / "secrets.sh"
    secrets.write_text("export HOME_LAT=52.0\nexport HOME_LON=21.0\n", encoding="utf-8")
    policy = load_policy(CONFIG, secrets)
    allowed = {*policy.allowed_packages, *policy.night_allowed_packages}
    assert not {a for a in allowed for b in BANNED_PACKAGES if a == b or a.startswith(f"{b}.")}
    assert policy_to_dict(policy)["banned_packages"] == sorted(BANNED_PACKAGES)
