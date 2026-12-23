"""Gate: Oksigenia SOS is visible during the day and hidden in the curfew.

kuhy on 2026-12-23 picked Oksigenia SOS (`com.oksigenia.oksigenia_sos`) to replace Personal Safety,
after being told that the pick also whitelists it. Only the day was put to him, not the night.
"""

from __future__ import annotations

import pathlib

from focus_policy.loader import load_policy

REPO_ROOT = pathlib.Path(__file__).resolve().parent.parent
CONFIG = REPO_ROOT / "config.sh"

OKSIGENIA = "com.oksigenia.oksigenia_sos"


def test_oksigenia_is_allowed_by_day_only(tmp_path: pathlib.Path) -> None:
    """Only the day list names it: he was asked about daytime only."""
    secrets = tmp_path / "config_secrets.sh"
    secrets.write_text("export HOME_LAT=52.0\nexport HOME_LON=21.0\n", encoding="utf-8")
    policy = load_policy(CONFIG, secrets)
    assert policy.is_allowed(OKSIGENIA)
    assert not policy.is_allowed(OKSIGENIA, during_curfew=True)
    assert OKSIGENIA not in (policy.lockdown_allowed_packages or ())
