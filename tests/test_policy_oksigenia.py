"""Gate: Oksigenia SOS is visible day and night, but not in a workday lockdown.

kuhy on 2026-12-23 picked Oksigenia SOS (`com.oksigenia.oksigenia_sos`) to replace Personal Safety,
and answered the night question the same day: "oksigenia SHOULD work at night". The lockdown was
not put to him, so it stays out of that list.
"""

from __future__ import annotations

import pathlib

from focus_policy.loader import load_policy

REPO_ROOT = pathlib.Path(__file__).resolve().parent.parent
CONFIG = REPO_ROOT / "config.sh"

OKSIGENIA = "com.oksigenia.oksigenia_sos"


def test_oksigenia_is_allowed_day_and_night(tmp_path: pathlib.Path) -> None:
    """In the day and night lists, not in the lockdown one."""
    secrets = tmp_path / "config_secrets.sh"
    secrets.write_text("export HOME_LAT=52.0\nexport HOME_LON=21.0\n", encoding="utf-8")
    policy = load_policy(CONFIG, secrets)
    assert policy.is_allowed(OKSIGENIA)
    assert policy.is_allowed(OKSIGENIA, during_curfew=True)
    assert OKSIGENIA not in (policy.lockdown_allowed_packages or ())
